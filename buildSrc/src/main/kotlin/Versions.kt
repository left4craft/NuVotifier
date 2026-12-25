// What we ship, the build plugins and test libraries are ranges within one major version. The lockfiles hold the versions
// in use: run `./gradlew dependencies --write-locks` after a change. What the server provides is exact.
object Versions {
    const val JUNIT = "5.+"
    const val JUNIT_PLATFORM = "1.+"
    const val MOCKITO = "5.+"
    const val FINDBUGS = "3.0.2"
    // As in Velocity 4.4.1.
    const val NETTYIO = "4.2.22.Final"
    const val GSON = "2.15.0"
}
