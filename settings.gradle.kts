pluginManagement {
    repositories {
        maven("https://maven.cefrium.com") { content { includeGroup("com.cefrium") } }
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven { url = uri("https://raw.githubusercontent.com/guardianproject/gpmaven/master") }
        maven("https://maven.cefrium.com") { content { includeGroup("com.cefrium") } }
        maven { url = uri("https://maven.mozilla.org/maven2/") }
    }
}
rootProject.name = "Nova"
include(":app", ":core:browser-policy")
