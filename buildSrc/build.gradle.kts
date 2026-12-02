plugins {
    `kotlin-dsl`
}

repositories {
    mavenCentral()
    gradlePluginPortal()
}

// No Shadow here, unlike the playbook template: PocketShulker bundles no library, so there is
// nothing to shade or relocate.
