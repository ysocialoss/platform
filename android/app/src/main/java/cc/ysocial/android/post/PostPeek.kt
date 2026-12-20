package cc.ysocial.android.post

internal object PostPeek {
    private const val LIMIT = 64
    private val posts = object : LinkedHashMap<String, Post>(LIMIT, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Post>) = size > LIMIT
    }

    @Synchronized
    fun put(post: Post) {
        posts[post.id] = post
    }

    @Synchronized
    fun get(id: String): Post? = posts[id]
}
