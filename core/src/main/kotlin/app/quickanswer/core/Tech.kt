package app.quickanswer.core

/** Technology names: finds them in notes, repairs them in speech, and catches invented ones in answers. */
object Tech {
    /** Common names. The key is how it is found, the value is how it is written. */
    private val KNOWN: Map<String, String> = ("Python Java Kotlin JavaScript TypeScript PHP Ruby Golang Rust Swift Scala Flutter Dart React Angular Vue Svelte Next.js Node.js Express NestJS Django Flask FastAPI " +
        "Spring Hibernate Laravel Rails .NET PostgreSQL Postgres MySQL MongoDB SQLite Oracle Redis Cassandra DynamoDB Firebase Supabase MariaDB Elasticsearch Neo4j Kafka RabbitMQ Celery GraphQL gRPC " +
        "WebSocket Docker Kubernetes Jenkins Terraform Ansible AWS Azure GCP Heroku Vercel Netlify Nginx Apache Git GitHub GitLab Linux JWT OAuth TensorFlow PyTorch Keras OpenCV Pandas NumPy " +
        "LangChain Ollama OpenAI Gemini Llama Whisper Pinecone Chroma FAISS Tailwind Bootstrap Redux jQuery HTML CSS Selenium Cypress Jest JUnit PyTest Postman Swagger Grafana Prometheus Airflow Spark Hadoop " +
        "Snowflake Tableau Streamlit Razorpay Stripe Twilio Arduino Raspberry MQTT ESP32 YOLO XGBoost Hive SQLAlchemy Prisma Mongoose Vite Webpack Figma Jira").split(" ").associateBy { it.lowercase() }

    /** What speech recognition often writes instead. */
    private val MISHEARD = listOf(
        "post ?gre(s|ss|y|at)? ?(sequel|sql|s q l|q l)" to "postgresql", "post ?(gres|gress|grass|grace|grays|greys|grease|grade)" to "postgres", "my (sequel|sql|s q l)" to "mysql", "mongo ?d ?b" to "mongodb", "sequel ?light" to "sqlite",
        "rest(ful)? a ?p ?i(s|'s)?" to "rest api", "\\ba p i s?\\b" to "api", "fast a ?p ?i" to "fastapi", "java ?script" to "javascript", "type ?script" to "typescript", "node (j s|js|jazz)" to "node.js", "next (j s|js)" to "next.js", "react (j s|js)" to "react",
        "jay ?son|j son" to "json", "j ?w ?t" to "jwt", "(cooper|cuban|cuber|kuber) ?net(e|i)?(s|es|ies|ees)" to "kubernetes", "a w s" to "aws", "g c p" to "gcp", "c i c d|ci cd" to "ci/cd", "d jango|jango" to "django", "o auth|oh auth" to "oauth",
        "web ?sockets?" to "websocket", "graph ?q ?l" to "graphql", "rabbit ?m ?q" to "rabbitmq", "read this cache" to "redis cache", "data ?base" to "database", "front end" to "frontend", "back end" to "backend",
        "o ?llama" to "ollama", "lang ?chain" to "langchain", "spring ?boot" to "spring boot", "u i" to "ui",
    ).map { Regex("\\b(?:${it.first})\\b", RegexOption.IGNORE_CASE) to it.second }

    private val TOKEN = Regex("[A-Za-z.][A-Za-z0-9.+#]*")
    private fun key(w: String) = w.lowercase().trimEnd('.').let { if (it == "postgresql") "postgres" else if (it == "js") "javascript" else it }

    fun find(text: String): Set<String> = TOKEN.findAll(text).map { it.value }
        .filter { w -> val k = w.lowercase().trimEnd('.'); val name = KNOWN[k]; name != null && (k !in COMMON || w.first().isUpperCase()) }
        .map(::key).toSet()

    /** Ordinary English words too. They count as technology only with a capital letter. */
    private val COMMON = setOf("express", "spring", "swift", "rust", "dart", "flask", "rails", "ruby", "react", "oracle", "apache", "spark", "hive", "chroma", "whisper", "stripe", "git", "go", "redux", "jest", "raspberry", "bootstrap", "gemini", "java", "prisma")

    fun name(key: String): String = KNOWN[key] ?: key

    /** Puts technology words back into recognised speech, using the words of the notes as a guide. */
    fun repair(heard: String, vocabulary: Set<String>): String {
        var out = heard
        for ((wrong, right) in MISHEARD) out = wrong.replace(out, right)
        val targets = vocabulary.filter { it.length >= 6 }
        if (targets.isEmpty()) return out
        val words = out.split(" ").filter { it.isNotEmpty() }.toMutableList()
        var i = 0
        while (i < words.size) {
            for (n in 3 downTo 2) {
                if (i + n > words.size) continue
                val run = words.subList(i, i + n)
                val joined = run.joinToString("").lowercase().trim('?', '.', ',')
                // One word split in pieces, such as "smart fridge" for SmartFridge.
                val hit = targets.firstOrNull { it == joined || (it.length >= 8 && it[0] == joined.firstOrNull() && Text.distance(it, joined) <= it.length / 7) } ?: continue
                repeat(n) { words.removeAt(i) }
                words.add(i, hit)
                break
            }
            i++
        }
        return words.joinToString(" ")
    }

    /** Distinctive words of the notes: names, products and technology. */
    fun vocabulary(notes: String): Set<String> {
        val names = Regex("\\b(?:[A-Z][a-z]+[A-Z][A-Za-z]+|[A-Z]{2,}[A-Za-z0-9]*|[A-Za-z]+[0-9]+)\\b").findAll(notes).map { it.value.lowercase() }
        return names.toSet() + find(notes)
    }

    /** What an interviewer usually offers instead. */
    private val RIVALS = listOf("postgres mysql mongodb sqlite oracle mariadb dynamodb cassandra firebase supabase", "fastapi django flask spring express nestjs laravel .net rails node.js", "react angular vue svelte next.js", "flutter kotlin swift",
        "python java javascript typescript golang php ruby rust", "redis", "kafka rabbitmq celery", "graphql", "docker", "kubernetes", "aws azure gcp heroku vercel netlify", "jwt oauth", "jenkins gitlab", "tensorflow pytorch keras", "ollama openai gemini langchain").map { it.split(" ") }

    /** The tool of the notes that does the job of a tool named in the question. */
    fun used(question: String, notes: String): String {
        val have = find(notes)
        return find(question).filter { it !in have }.mapNotNull { asked -> RIVALS.firstOrNull { asked in it }?.firstOrNull { it in have } }.joinToString(" ")
    }

    /** "Why did you use X and not Y" for the tools in the notes, in the ways it is asked. */
    fun choices(notes: String, most: Int = 12): List<List<String>> {
        val found = TOKEN.findAll(notes).map { it.value }.flatMap { w -> find(w).toList() }.distinct().toList()
        return found.mapNotNull { t -> RIVALS.firstOrNull { t in it }?.let { t to (it - t) } }.take(most).map { (t, others) ->
            listOf("Why did you use ${name(t)}?", "why $t", "why did you choose $t", "why $t only", "what is the reason for using $t", "why not something else instead of $t") + others.take(9).flatMap { o -> listOf("why $t and not $o", "why not $o") }
        }
    }
}
