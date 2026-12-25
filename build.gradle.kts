logger.lifecycle("""
*******************************************
 You are building NuVotifier!
 If you encounter trouble:
 1) Try running 'build' in a separate Gradle run
 2) Use gradlew and not gradle
 3) If you still need help, you should reconsider building NuVotifier!

 Output files will be in [subproject]/build/libs
*******************************************
""")


applyRootArtifactoryConfig()

if (!project.hasProperty("gitCommitHash")) {
    ext["gitCommitHash"] = try {
        providers.exec {
            commandLine("git", "rev-parse", "--short", "HEAD")
        }.standardOutput.asText.get().trim()
    } catch (e: Exception) {
        logger.warn("Error getting commit hash", e)

        "no.git.id"
    }
}

// So that `./gradlew dependencies --write-locks` covers every subproject and buildSrc.
tasks.named("dependencies") { dependsOn(subprojects.map { "${it.path}:dependencies" }) }
