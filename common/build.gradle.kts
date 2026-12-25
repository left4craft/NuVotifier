plugins {
    `java-library`
}

applyPlatformAndCoreConfiguration()
applyCommonArtifactoryConfig()

dependencies {
    "api"(project(":nuvotifier-api"))
    "compileOnly"("io.netty:netty-handler:${Versions.NETTYIO}")
    "compileOnly"("io.netty:netty-codec-haproxy:${Versions.NETTYIO}")
    "compileOnly"("io.netty:netty-transport-native-epoll:${Versions.NETTYIO}:linux-x86_64")
    "compileOnly"("com.google.code.gson:gson:${Versions.GSON}")
    "testImplementation"("org.json:json:20+") // retain this for testing reasons
    "testImplementation"("com.google.guava:guava:33.+")
}