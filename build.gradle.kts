plugins {
    alias(libs.plugins.kotlinJvm) apply false
    alias(libs.plugins.kotlinSpring) apply false
    alias(libs.plugins.springBoot) apply false
    alias(libs.plugins.springDependencyManagement) apply false
    alias(libs.plugins.ktlint) apply false
    alias(libs.plugins.mavenPublish) apply false
    alias(libs.plugins.kapt) apply false
}

subprojects {
    apply(plugin = rootProject.libs.plugins.ktlint.get().pluginId)

    configure<org.jlleitschuh.gradle.ktlint.KtlintExtension> {
        version.set(rootProject.libs.versions.ktlintEngine)
        android.set(true)
    }

    // ktlint ships its own Kotlin parser, so keep the Kotlin version it asks for. Spring's dependency-management
    // plugin would otherwise force the Boot BOM's newer Kotlin onto it (crashing ktlint); its rule is added just
    // before resolution, so ours is registered after evaluation to run last.
    afterEvaluate {
        configurations.matching { it.name.startsWith("ktlint") }.configureEach {
            incoming.beforeResolve {
                resolutionStrategy.eachDependency {
                    if (requested.group == "org.jetbrains.kotlin" && requested.version != null) useVersion(requested.version!!)
                }
            }
        }
    }
}