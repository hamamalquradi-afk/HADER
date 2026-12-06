package com.hader.attendance

import org.json.JSONObject
import java.security.MessageDigest
import java.util.Base64

/** Proof of envelope validation, not authorization to write or overwrite local enrollment. */
internal class VerifiedLegacyEnrollment private constructor(
    val ownerKey: String,
    private val authenticatedJson: String,
) {
    /** Return a new parsed copy; callers cannot mutate the authenticated snapshot. */
    fun payload(): JSONObject = JSONObject(authenticatedJson)

    companion object {
        fun fingerprint(key: String): String =
            MessageDigest.getInstance("SHA-256").digest(Base64.getDecoder().decode(key))
                .joinToString("") { "%02x".format(it.toInt() and 255) }

        fun verify(
            identity: DeviceIdentity,
            token: String,
            expectedChallenge: String,
            expectedFingerprint: String,
            clock: () -> Long = System::currentTimeMillis,
        ): VerifiedLegacyEnrollment {
            require(token.length < 2_000_000)
            val parts = token.trim().split("|")
            require(parts.size == 6 && parts[0] == "HADER-GRANT-v2")
            val key = parts[1]
            require(key.length <= 512 &&
                fingerprint(key).equals(expectedFingerprint.replace(" ", "").trim(), true) &&
                DeviceIdentity.verify(key, parts.take(5).joinToString("|"), parts[5])
            ) { "توقيع المندوب أو بصمته غير صحيح" }
            val decrypted = identity.decryptGrant(key, parts[2], parts[3], parts[4])
            val j = JSONObject(decrypted)
            require(j.getString("kind") == "HADER-GRANT-v2" && j.getString("ownerKey") == key &&
                j.getString("key") == identity.publicKey && expectedChallenge.isNotBlank() &&
                j.getString("challenge") == expectedChallenge && clock() < j.getLong("expires")
            ) { "التفويض غير صالح لهذا الجهاز" }
            return VerifiedLegacyEnrollment(key, decrypted)
        }
    }
}
