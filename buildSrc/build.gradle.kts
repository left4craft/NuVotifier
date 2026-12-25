plugins {
    `kotlin-dsl`
}

repositories {
    mavenCentral()
    gradlePluginPortal()
    // Only for what Central and the portal don't have, so that nobody can pass off their own copy of another's libraries.
    exclusiveContent {
        forRepository { maven("https://repo.spongepowered.org/repository/maven-public/") }
        filter { includeGroupAndSubgroups("org.spongepowered") }
    }
    exclusiveContent {
        forRepository { maven("https://maven.fabricmc.net/") }
        filter { includeGroupAndSubgroups("net.fabricmc") }
    }
}

dependencies {
    implementation(gradleApi())
    implementation("com.gradleup.shadow:shadow-gradle-plugin:9.+")
    implementation("org.jfrog.buildinfo:build-info-extractor-gradle:6.+")
    implementation("org.spongepowered:spongegradle-plugin-development:2.+")
    implementation("net.fabricmc:fabric-loom:1.+")
}
