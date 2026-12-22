package sh.ory.oryclient.support

internal object Fixtures {
    fun load(name: String): String =
        requireNotNull(Fixtures::class.java.classLoader?.getResource("fixtures/$name.json")) {
            "Missing fixture: $name"
        }.readText()
}
