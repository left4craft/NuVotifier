import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar

plugins {
    `java-library`
    id("net.fabricmc.fabric-loom")
}

applyPlatformAndCoreConfiguration(javaRelease = 25)
applyShadowConfiguration()
applyCommonArtifactoryConfig()

configurations {
    compileClasspath.get().extendsFrom(create("shadeOnly"))
    // No lockfile, so name only exact versions here. It would hold all of Minecraft's own libraries, which differ between
    // Mac and Linux and which we don't ship. Only the test libraries every project gets float, and there are no tests.
    all { resolutionStrategy.deactivateDependencyLocking() }
}

dependencies {
    minecraft("com.mojang:minecraft:26.2")
    // Minecraft 26.x ships unobfuscated - no mappings and no mod remapping needed
    "compileOnly"("net.fabricmc:fabric-loader:0.19.3")

    // Make a set of all api modules we wish to use
    setOf(
        "fabric-api-base",
        "fabric-command-api-v2",
        "fabric-lifecycle-events-v1",
        "fabric-networking-api-v1"
    ).forEach {
        // Add each module as a dependency
        "compileOnly"(fabricApi.module(it, "0.157.0+26.2"))
    }

    "implementation"("org.yaml:snakeyaml:2.7")
    "implementation"("me.lucko:fabric-permissions-api:0.7.0")
    "include"("me.lucko:fabric-permissions-api:0.7.0")


    "api"(project(":nuvotifier-api"))
    "api"(project(":nuvotifier-common"))
}

tasks.named<Copy>("processResources") {
    val internalVersion = project.ext["internalVersion"]
    inputs.property("internalVersion", internalVersion)
    filesMatching("fabric.mod.json") {
        expand(mapOf("internalVersion" to internalVersion))
    }
}

tasks.named<ShadowJar>("shadowJar") {
    configurations = listOf(project.configurations["shadeOnly"], project.configurations["runtimeClasspath"])

    relocate("org.yaml", "com.vexsoftware.votifier.libs.org.yaml")
    dependencies {
        include(dependency(":nuvotifier-api"))
        include(dependency(":nuvotifier-common"))
        include(dependency("org.yaml:snakeyaml:"))
    }
}

tasks.named("assemble").configure {
    dependsOn("shadowJar")
}
