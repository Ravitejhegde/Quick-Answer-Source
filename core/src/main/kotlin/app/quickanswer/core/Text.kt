package app.quickanswer.core

import java.util.Locale

/** Word handling shared by search, question matching and answer checking. */
object Text {
    private val STOP = ("a an the is are was were be been being am do does did done doing have has had having i me my we our us you your he she it its they them their this that these those " +
        "to of in on at by for from with as and or but if so than then there here can could would should will shall may might must just also very really actually basically like okay ok " +
        "please tell explain describe say give let about into over out up down not no yes hmm um uh yahh yeah yaa ya well now what which who whom whose when where why how " +
        "some any all more most much many bit little something anything kind sort thing things sir madam mam").split(" ").toSet()

    /** Words that mean the same in an interview. Everything maps to one form. */
    private val SAME = mapOf(
        "application" to "project", "app" to "project", "system" to "project", "product" to "project", "software" to "project", "website" to "project",
        "db" to "database", "databases" to "database", "dbs" to "database",
        "stack" to "technology", "technologies" to "technology", "tech" to "technology", "tools" to "technology", "tool" to "technology", "frameworks" to "technology",
        "framework" to "technology", "language" to "technology", "languages" to "technology", "libraries" to "technology", "library" to "technology",
        "built" to "build", "building" to "build", "develop" to "build", "developed" to "build", "developing" to "build", "made" to "build", "make" to "build", "created" to "build", "create" to "build",
        "implemented" to "build", "implement" to "build",
        "used" to "use", "using" to "use", "uses" to "use", "utilised" to "use", "chose" to "choose", "chosen" to "choose", "choosing" to "choose", "select" to "choose", "selected" to "choose", "picked" to "choose",
        "difficulties" to "challenge", "difficulty" to "challenge", "difficult" to "challenge", "challenges" to "challenge", "challenging" to "challenge", "hardest" to "challenge", "hard" to "challenge",
        "problems" to "challenge", "problem" to "challenge", "issues" to "challenge", "issue" to "challenge", "tough" to "challenge", "toughest" to "challenge",
        "responsibility" to "role", "responsibilities" to "role", "contribution" to "role", "contributions" to "role", "contributed" to "role", "part" to "role",
        "secure" to "security", "secured" to "security", "securing" to "security", "authentication" to "login", "authenticate" to "login", "authorization" to "login", "auth" to "login",
        "scale" to "scaling", "scales" to "scaling", "scalable" to "scaling", "scalability" to "scaling",
        "deploy" to "deployment", "deployed" to "deployment", "hosted" to "deployment", "hosting" to "deployment", "host" to "deployment",
        "tests" to "test", "testing" to "test", "tested" to "test",
        "improve" to "improvement", "improvements" to "improvement", "improving" to "improvement", "enhancement" to "improvement", "enhancements" to "improvement",
        "features" to "feature", "functionality" to "feature", "functionalities" to "feature", "modules" to "feature", "module" to "feature",
        "postgresql" to "postgres", "postgres" to "postgres", "kubernetes" to "kubernetes", "jenkins" to "jenkins", "pandas" to "pandas", "apis" to "api", "architectural" to "architecture", "design" to "architecture", "structure" to "architecture",
        "benefits" to "benefit", "advantage" to "benefit", "advantages" to "benefit", "users" to "user", "customers" to "user", "customer" to "user",
        "performance" to "speed", "fast" to "speed", "faster" to "speed", "optimise" to "speed", "optimize" to "speed", "optimised" to "speed", "optimized" to "speed",
        "handling" to "handle", "handled" to "handle", "handles" to "handle", "working" to "work", "works" to "work", "worked" to "work",
    )

    private val WORD = Regex("[a-z0-9]+(?:[.+#][a-z0-9+#]+|[+#]+)*")

    /** Every word, lower case, in order. */
    fun raw(text: String): List<String> = WORD.findall(text.lowercase(Locale.ROOT).replace("'", "").replace("\u2019", ""))

    private fun Regex.findall(s: String) = findAll(s).map { it.value }.toList()

    fun canon(word: String): String {
        SAME[word]?.let { return it }
        if (word.length > 4 && word.endsWith("s") && !word.endsWith("ss") && !word.endsWith("us") && !word.endsWith("is")) return word.dropLast(1).let { SAME[it] ?: it }
        return word
    }

    /** Words that carry meaning, in one common form. */
    fun content(text: String): List<String> = raw(text).filter { it !in STOP }.map(::canon)

    fun sentences(text: String): List<String> =
        text.replace(Regex("[ \\t\\r\\n]+"), " ").trim().split(Regex("(?<=[.!?])(?<!\\b(?:Mr|Dr|vs|e\\.g|i\\.e|No)\\.)\\s+(?=[\"A-Z0-9])")).map { it.trim() }.filter { it.isNotEmpty() }

    /** Share of the words of [part] that are found in [whole]. */
    fun contained(part: Collection<String>, whole: Collection<String>): Double {
        if (part.isEmpty()) return 0.0
        val set = whole.toHashSet()
        return part.count { it in set }.toDouble() / part.size
    }

    fun similar(a: String, b: String): Double {
        val x = content(a).toSet(); val y = content(b).toSet()
        if (x.isEmpty() || y.isEmpty()) return if (raw(a) == raw(b)) 1.0 else 0.0
        return (x intersect y).size.toDouble() / minOf(x.size, y.size)
    }

    fun distance(a: String, b: String): Int {
        var row = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val next = IntArray(b.length + 1); next[0] = i
            for (j in 1..b.length) next[j] = minOf(row[j] + 1, next[j - 1] + 1, row[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            row = next
        }
        return row[b.length]
    }

    /** Removes markdown and stage directions so that the answer reads like speech. */
    fun clean(text: String): String = text
        .replace(Regex("\\*\\*|__|`|^#+\\s*", RegexOption.MULTILINE), "")
        .replace(Regex("^\\s*[-*•]\\s+", RegexOption.MULTILINE), "")
        .replace(Regex("[\\u2014\\u2013]"), ", ")
        .replace(Regex("\\s*\\n+\\s*"), " ").replace(" ,", ",").replace(Regex(" {2,}"), " ").trim().trim('"').trim()
}
