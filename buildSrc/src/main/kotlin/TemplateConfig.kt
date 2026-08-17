import org.gradle.api.Project
import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.api.tasks.Sync
import org.gradle.kotlin.dsl.register
import org.gradle.kotlin.dsl.the

/**
 * Replaces the retired blossom plugin: compiles main java sources from a filtered
 * copy in which "@version@" is replaced with the project's internalVersion.
 */
fun Project.applyVersionTokenReplacement() {
    val internalVersion = ext["internalVersion"].toString()
    val filteredDir = layout.buildDirectory.dir("generated/filteredSrc")
    val filterSources = tasks.register<Sync>("filterJavaSources") {
        from("src/main/java")
        into(filteredDir)
        filter { line: String -> line.replace("@version@", internalVersion) }
    }
    the<JavaPluginExtension>().sourceSets.named("main") {
        java.setSrcDirs(listOf(filterSources))
    }
}
