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
        // gpmaven is a GitHub raw-content Maven repository. Restrict it to
        // namespaces actually published there; otherwise Gradle probes it for
        // unrelated AndroidX, Mozilla and Cefrium modules and can trigger
        // GitHub's per-origin connection limit during parallel resolution.
        maven {
            url = uri("https://raw.githubusercontent.com/guardianproject/gpmaven/master")
            content {
                includeGroupByRegex("^(info\\.guardianproject|info\\.pluggabletransports|org\\.contentauth|org\\.proofmode|org\\.torproject|org\\.witness|matrix\\.sdk2)(\\..*)?$")
            }
        }
        maven("https://maven.cefrium.com") { content { includeGroup("com.cefrium") } }
        maven { url = uri("https://maven.mozilla.org/maven2/") }
    }
}
rootProject.name = "Nova"
include(":app", ":core:browser-policy")
