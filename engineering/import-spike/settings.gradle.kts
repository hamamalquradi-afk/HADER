pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
 repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
 repositories {
  google(); mavenCentral()
  // Candidate evaluation only. JitPack cannot resolve unrelated groups.
  maven { url=uri("https://jitpack.io"); content { includeGroup("cz.adaptech.tesseract4android") } }
 }
}
rootProject.name="HaderImportSpike"
include(":probe")

include(":paddle")
