# حاضر | HADER

Offline Android attendance for academic groups. One app provides Arabic RTL views for representatives, scoped deputies, teachers and students. No Internet permission or external service is required for everyday use.

The app includes roster import from CSV/XLSX, approved timetables, device enrollment, attendance through BLE, QR and manual review, local signed attendance exchange, PDF/CSV reports, and encrypted backup for the same installation. Offline revocation reaches another device only after that device applies the signed update.

## Release status

- [STABLE-TEST #38](https://github.com/hamamalquradi-afk/HADER/actions/runs/49153408885) passed 310 automated tests and four same-certificate emulator upgrade paths. It is a test candidate, not the production release.
- The isolated V3.0 candidate adds protected responsibility handover. A targeted Android 8 emulator test verified persistence and PDF/CSV reporting for 500 synthetic students. This is not physical-device performance or acceptance evidence.
- Final integration verification, the two-phone acceptance pass, and production signing remain separate gates. Do not enter real student data into a test build. A same-installation backup is not a signing-key migration procedure.

See the [engineering policy](docs/build/AUTONOMOUS-ENGINEERING-AUTHORITY.md) and [signing policy](docs/build/SIGNING-POLICY.md).
