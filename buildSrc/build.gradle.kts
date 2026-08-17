plugins {
    `kotlin-dsl`
}

repositories {
    mavenCentral()
    gradlePluginPortal()
    maven {
        name = "sponge"
        url = uri("https://repo.spongepowered.org/repository/maven-public/")
    }
    maven {
        name = "fabric"
        url = uri("https://maven.fabricmc.net/")
    }
}

dependencies {
    implementation(gradleApi())
    implementation("com.gradleup.shadow:shadow-gradle-plugin:9.6.1")
    implementation("org.jfrog.buildinfo:build-info-extractor-gradle:6.0.4")
    implementation("org.spongepowered:spongegradle-plugin-development:2.3.0")
    implementation("net.fabricmc:fabric-loom:1.17-SNAPSHOT")
}
