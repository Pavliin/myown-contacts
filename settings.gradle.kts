pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
// Bibliothèque commune, construite avec l'appli (build composite) : le clone voisin
// ../myown-android-core s'il existe (développement), sinon le sous-module core/, figé sur un
// commit précis (CI, releases, F-Droid : on reconstruit toujours la même chose).
val coreDir = listOf("../myown-android-core", "core").firstOrNull { file("$it/settings.gradle.kts").exists() }
    ?: error("Bibliothèque commune absente : git submodule update --init, ou cloner myown-android-core à côté")
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
    // Un seul catalogue de versions pour tous les dépôts : celui de la bibliothèque commune.
    versionCatalogs { create("libs") { from(files("$coreDir/gradle/libs.versions.toml")) } }
}
rootProject.name = "myown-contacts"
includeBuild(coreDir)
include(":app")
