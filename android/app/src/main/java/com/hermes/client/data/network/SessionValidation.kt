package com.hermes.client.data.network

/** In-memory only. A validator always travels with its exact representation. */
internal class SessionPages(private val maxChars: Int = 4 * 1024 * 1024) {
    data class Owner(val origin: String, val account: String?, val login: String?, val device: String, val mode: String)
    class Page(val body: String, val tag: String?)
    private val pages = LinkedHashMap<String, Page>(16, 0.75f, true)
    private var owner: Owner? = null
    private var chars = 0
    private var epoch = 0L

    @Synchronized fun reset() {
        epoch++
        owner = null
        pages.clear()
        chars = 0
    }

    @Synchronized fun begin(scope: Owner, path: String, batch: SessionValidation): Read {
        if (owner != scope) {
            reset()
            owner = scope
        }
        return Read(epoch, path, pages[path], batch)
    }

    inner class Read(
        private val generation: Long,
        private val path: String,
        val previous: Page?,
        private val batch: SessionValidation,
    ) {
        fun headers(value: String?): String? {
            val tag = value?.takeIf { TAG.matches(it) }
            if (tag != null && previous?.tag != null && previous.tag != tag) batch.changed()
            return tag
        }

        fun accept(body: String, tag: String?) {
            if (previous != null && previous.body != body) batch.changed()
            val page = if (body.length <= maxChars) Page(body, tag) else null
            batch.stage(page?.body?.length ?: 0, maxChars) {
                synchronized(this@SessionPages) {
                    // Do not resurrect a retired login or overwrite a concurrent response.
                    if (generation == epoch && pages[path] === previous) {
                        chars -= pages.remove(path)?.body?.length ?: 0
                        if (page != null) {
                            pages[path] = page
                            chars += page.body.length
                            while (chars > maxChars || pages.size > 32) {
                                chars -= pages.remove(pages.keys.first())!!.body.length
                            }
                        }
                    }
                }
            }
        }
    }

    companion object {
        val TAG = Regex("\"(?:hr1-)?[a-f0-9]{64}\"")
    }
}

/** Publish only after parsing, pagination and repository validation succeed. */
internal class SessionValidation(val changed: () -> Unit) :
    kotlin.coroutines.AbstractCoroutineContextElement(Key) {
    companion object Key : kotlin.coroutines.CoroutineContext.Key<SessionValidation>
    private class Write(val chars: Int, val publish: () -> Unit)
    private val writes = java.util.ArrayDeque<Write>()
    internal var stagedChars = 0
        private set

    internal fun stage(chars: Int, limit: Int, publish: () -> Unit) {
        while (writes.size >= 32 || stagedChars + chars > limit) {
            stagedChars -= writes.removeFirst().chars
        }
        writes.add(Write(chars, publish))
        stagedChars += chars
    }

    internal fun commit() = writes.forEach { it.publish() }
}
