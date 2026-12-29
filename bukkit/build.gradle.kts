import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar

plugins {
    `java-library`
}

applyPlatformAndCoreConfiguration(javaRelease = 25)
applyShadowConfiguration()
applyCommonArtifactoryConfig()

repositories {
    exclusiveContent {
        forRepository { maven("https://repo.papermc.io/repository/maven-public/") }
        filter { includeGroupAndSubgroups("io.papermc"); includeGroup("com.mojang"); includeGroup("net.md-5") }
    }
}

configurations {
    compileClasspath.get().extendsFrom(create("shadeOnly"))
}

dependencies {
    "compileOnly"(libs.paper.api)
    "api"(project(":nuvotifier-api"))
    "api"(project(":nuvotifier-common"))

    // The server brings Netty, the tests don't.
    "testImplementation"("io.netty:netty-handler:${Versions.NETTYIO}")
    "testImplementation"("io.netty:netty-transport-classes-epoll:${Versions.NETTYIO}")
}


tasks.named<Copy>("processResources") {
    val internalVersion = project.ext["internalVersion"]
    inputs.property("internalVersion", internalVersion)
    filesMatching("plugin.yml") {
        expand(mapOf("internalVersion" to internalVersion))
    }
}

tasks.named<Jar>("jar") {
    val projectVersion = project.version
    inputs.property("projectVersion", projectVersion)
    manifest {
        attributes("Implementation-Version" to projectVersion)
    }
}

tasks.named<ShadowJar>("shadowJar") {
    configurations = listOf(project.configurations["shadeOnly"], project.configurations["runtimeClasspath"])

    dependencies {
        include(dependency(":nuvotifier-api"))
        include(dependency(":nuvotifier-common"))
    }
}

tasks.named("assemble").configure {
    dependsOn("shadowJar")
}
