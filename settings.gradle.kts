pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
    // Un seul catalogue de versions pour tous les dépôts : celui de la bibliothèque commune.
    versionCatalogs { create("libs") { from(files("../myown-android-core/gradle/libs.versions.toml")) } }
}
rootProject.name = "myown-contacts"
// La bibliothèque commune est construite avec l'appli (build composite) : cloner
// myown-android-core à côté de ce dépôt.
includeBuild("../myown-android-core")
include(":app")
