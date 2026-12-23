// Artifact-first (magisk-build-logic Wave 0, magisk-xposed-kit Wave 1): the
// magisk.* convention plugins and the xposed kit resolve as artifacts from
// their projects' GitLab Maven package registries (public projects; anonymous
// reads need no credentials). Escape hatches for kit-side development:
// -PbuildLogicSource=true restores the composite build over a manual clone of
// shared/magisk-build-logic at build-logic/, and -PkitSource=true over a
// manual clone of shared/magisk-xposed-kit at magisk-xposed-kit/ (the gitlink
// retired with Wave 1); -PbuildLogicVersion pins a different artifact version
// for smoke tests. -PuiKitSource=true restores the composite build over a
// manual clone of shared/magisk-ui-kit at magisk-ui-kit/ (Wave 2 retired the
// ui-kit gitlink).
pluginManagement {
    // Read inside the block on purpose: pluginManagement is evaluated before the
    // rest of the settings script, so script-level vals are out of scope here.
    val buildLogicSource = providers.gradleProperty("buildLogicSource").orNull?.toBoolean() == true
    val buildLogicVersion = providers.gradleProperty("buildLogicVersion").getOrElse("1.0.0")
    if (buildLogicSource) {
        includeBuild("build-logic")
    } else {
        repositories {
            // GitLab Maven package registry of magisk3171/shared/magisk-build-logic.
            maven("https://gitlab.com/api/v4/projects/83955125/packages/maven")
        }
        resolutionStrategy {
            eachPlugin {
                if (requested.id.id.startsWith("magisk.")) {
                    useVersion(buildLogicVersion)
                }
            }
        }
    }
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        // GitLab Maven package registry of magisk3171/shared/magisk-xposed-kit.
        maven("https://gitlab.com/api/v4/projects/83955135/packages/maven")
        // GitLab Maven package registry of magisk3171/shared/magisk-ui-kit
        // (Wave 2; public project, anonymous reads need no credentials).
        maven("https://gitlab.com/api/v4/projects/83955132/packages/maven")
        google()
        mavenCentral()
        maven("https://jitpack.io") {
            name = "JitPack"
            content {
                includeGroupByRegex("com\\.github\\..*")
            }
        }
        maven {
            name = "GitLabPackages"
            url = uri(
                providers.gradleProperty("gitlab.maven.url").orNull
                    ?: System.getenv("GITLAB_MAVEN_URL")
                    ?: "https://gitlab.com/api/v4/projects/84113188/packages/maven",
            )
            content {
                includeGroup("rustls")
            }
        }
    }
}

include(
    ":app",
    ":desktop",
    ":desktop:data",
    ":desktop:core",
    ":benchmark:macro",
    ":hook:entry",
    ":runtime",
    ":mobile:core",
    ":policy",
    ":mobile:ui",
    ":mobile:feature:common",
    ":mobile:feature:setup",
    ":mobile:feature:overview",
    ":mobile:feature:settings",
    ":mobile:feature:verification",
    ":mobile:feature:appconfig",
    ":mobile:feature:relayconfig",
    ":mobile:feature:sender",
    ":mobile:feature:forward",
    ":mobile:feature:scheduled",
    ":mobile:feature:record",
    ":mobile:feature:rule",
    ":mobile:feature:backup",
    ":relay:android",
    ":relay:matrix-e2ee",
    ":relay:contract",
    ":xpbridge:core",
    ":xpbridge:android:api",
    ":smscode-core:hook",
    ":smscode-core:rule",
    ":smscode-core:domain",
    ":smscode-core:contract",
    ":smscode-core:runtime",
    ":smscode-core:verification",
    ":smscode-core:verification-runtime",
    ":smscode-core:db",
    ":magisk-forward-core:contract",
    ":magisk-forward-core:capture",
    ":magisk-forward-core:runtime",
    ":magisk-forward-core:engine",
    ":magisk-forward-core:engine:api",
    ":magisk-forward-core:sender:api",
    ":magisk-forward-core:net",
    ":magisk-forward-core:security",
    ":magisk-forward-core:sender",
    ":magisk-forward-core:db",
    ":magisk-forward-core",
    ":features:matrix_e2ee",
    ":features:matrix_e2ee_plugin",
)

// Explicitly remap moved smscode-core physical paths
project(":smscode-core:hook").projectDir = file("smscode/core/hook")
project(":smscode-core:rule").projectDir = file("smscode/core/rule")
project(":smscode-core:domain").projectDir = file("smscode/core/domain")
project(":smscode-core:contract").projectDir = file("smscode/core/contract")
project(":smscode-core:runtime").projectDir = file("smscode/core/runtime")
project(":smscode-core:verification").projectDir = file("smscode/core/verification")
project(":smscode-core:verification-runtime").projectDir = file("smscode/core/verification-runtime")
project(":smscode-core:db").projectDir = file("smscode/core/db")
project(":smscode-core").projectDir = file("smscode/core")
project(":magisk-forward-core:contract").projectDir = file("forward/core/contract")
project(":magisk-forward-core:capture").projectDir = file("forward/core/capture")
project(":magisk-forward-core:runtime").projectDir = file("forward/core/runtime")
project(":magisk-forward-core:engine").projectDir = file("forward/core/engine")
project(":magisk-forward-core:engine:api").projectDir = file("forward/core/engine/api")
project(":magisk-forward-core:sender:api").projectDir = file("forward/core/sender/api")
project(":magisk-forward-core:net").projectDir = file("forward/core/net")
project(":magisk-forward-core:security").projectDir = file("forward/core/security")
project(":magisk-forward-core:sender").projectDir = file("forward/core/sender")
project(":magisk-forward-core:db").projectDir = file("forward/core/db")
project(":magisk-forward-core").projectDir = file("forward/core")

// Wave 1: the kit is consumed through the catalog (libs.xposed.*). This escape
// hatch keeps kit-side development possible: -PkitSource=true includeBuilds a
// manual clone of shared/magisk-xposed-kit placed at magisk-xposed-kit/; its
// xposed-* publications substitute the catalog modules, so no dependency line
// changes for a kit experiment.
if (providers.gradleProperty("kitSource").orNull?.toBoolean() == true) {
    includeBuild("magisk-xposed-kit") {
        // Explicit substitution: Gradle's automatic detection never sees the
        // xposed-* artifact ids the magisk.maven.publish convention assigns in
        // afterEvaluate, so map every coordinate this build consumes onto its
        // kit project. Consuming another kit module means adding a substitute() line.
        dependencySubstitution {
            substitute(module("io.github.magisk317.kit:xposed-kit"))
                .using(project(":"))
            substitute(module("io.github.magisk317.kit:xposed-contract"))
                .using(project(":contract"))
            substitute(module("io.github.magisk317.kit:xposed-logging"))
                .using(project(":logging"))
            substitute(module("io.github.magisk317.kit:xposed-diagnostics"))
                .using(project(":diagnostics"))
            substitute(module("io.github.magisk317.kit:xposed-capability"))
                .using(project(":capability"))
            substitute(module("io.github.magisk317.kit:xposed-runtime"))
                .using(project(":runtime"))
            substitute(module("io.github.magisk317.kit:xposed-permission"))
                .using(project(":permission"))
            substitute(module("io.github.magisk317.kit:xposed-keepalive"))
                .using(project(":keepalive"))
            substitute(module("io.github.magisk317.kit:xposed-backup"))
                .using(project(":backup"))
            substitute(module("io.github.magisk317.kit:xposed-backup-webdav"))
                .using(project(":backup-webdav"))
            substitute(module("io.github.magisk317.kit:xposed-service"))
                .using(project(":service"))
            substitute(module("io.github.magisk317.kit:xposed-capture"))
                .using(project(":capture"))
        }
    }
}

// Explicitly remap moved android libraries physical paths to 'modules/'
project(":policy").projectDir = file("modules/policy")
project(":hook:entry").projectDir = file("modules/hook/entry")
project(":relay:android").projectDir = file("modules/relay/android")
project(":relay:matrix-e2ee").projectDir = file("modules/relay/matrix-e2ee")
project(":relay:contract").projectDir = file("modules/relay/contract")
project(":runtime").projectDir = file("modules/runtime")
project(":xpbridge:core").projectDir = file("modules/xpbridge/core")
project(":xpbridge:android:api").projectDir = file("modules/xpbridge/android/api")
project(":features:matrix_e2ee").projectDir = file("features/matrix-e2ee")
project(":features:matrix_e2ee_plugin").projectDir = file("features/matrix-e2ee-plugin")

// Map intermediate projects so Gradle knows their directories
project(":hook").projectDir = file("modules/hook")
project(":relay").projectDir = file("modules/relay")
project(":xpbridge").projectDir = file("modules/xpbridge")
project(":xpbridge:android").projectDir = file("modules/xpbridge/android")
project(":desktop:data").projectDir = file("modules/desktop/data")
project(":desktop:core").projectDir = file("modules/desktop/core")
// Wave 2: the ui-kit is consumed through the catalog (libs.ui.kit and the
// uikit-* artifacts). This escape hatch keeps kit-side development possible:
// -PuiKitSource=true includeBuilds a manual clone of shared/magisk-ui-kit
// placed at magisk-ui-kit/; its publications substitute the catalog modules,
// so no dependency line changes for a kit experiment. Explicit substitution:
// Gradle's automatic detection never sees the uikit artifact ids the
// magisk.maven.publish convention assigns in afterEvaluate.
if (providers.gradleProperty("uiKitSource").orNull?.toBoolean() == true) {
    includeBuild("magisk-ui-kit") {
        dependencySubstitution {
            substitute(module("io.github.magisk317.kit:uikit"))
                .using(project(":"))
            substitute(module("io.github.magisk317.kit:uikit-backup"))
                .using(project(":backup"))
            substitute(module("io.github.magisk317.kit:uikit-billing"))
                .using(project(":billing"))
            substitute(module("io.github.magisk317.kit:uikit-governance-play"))
                .using(project(":governance"))
            substitute(module("io.github.magisk317.kit:uikit-governance-github"))
                .using(project(":governance"))
        }
    }
}
