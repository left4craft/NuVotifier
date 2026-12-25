plugins {
    `java-library`
}

applyPlatformAndCoreConfiguration()
applyCommonArtifactoryConfig()

dependencies {
    "compileOnly"("com.google.code.gson:gson:${Versions.GSON}")
}
