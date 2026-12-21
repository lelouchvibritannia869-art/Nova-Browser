package com.nova.browser.engine

/** Owns mutable tab storage; BrowserTabManager owns selection and lifecycle rules. */
internal class BrowserTabCollection(initialTabs: List<BrowserTab>) : AbstractMutableList<BrowserTab>() {
    private val items = initialTabs.distinctBy { it.id }.toMutableList()

    override val size: Int get() = items.size
    override fun get(index: Int): BrowserTab = items[index]

    override fun set(index: Int, element: BrowserTab): BrowserTab {
        items[index] // Validate the index before checking ID uniqueness.
        require(items.indices.none { it != index && items[it].id == element.id }) {
            "A tab collection cannot contain duplicate tab IDs"
        }
        return items.set(index, element)
    }

    override fun add(index: Int, element: BrowserTab) {
        require(index in 0..items.size) { "Tab insertion index is out of bounds" }
        require(items.none { it.id == element.id }) {
            "A tab collection cannot contain duplicate tab IDs"
        }
        items.add(index, element)
    }

    override fun removeAt(index: Int): BrowserTab = items.removeAt(index)
}

class BrowserTabManager(initialTabs: List<BrowserTab> = emptyList(), activeId: String? = null) {
    private val tabs = BrowserTabCollection(initialTabs)
    var activeTabId: String? = activeId?.takeIf { id -> tabs.any { it.id == id } } ?: tabs.firstOrNull()?.id
        private set
    fun all(): List<BrowserTab> = tabs.toList()
    fun active(): BrowserTab? = tabs.firstOrNull { it.id == activeTabId }
    fun find(id: String): BrowserTab? = tabs.firstOrNull { it.id == id }
    fun count(): Int = tabs.size
    fun canCreate(mode: TabMode = TabMode.NORMAL): Boolean = when (mode) {
        TabMode.NORMAL -> normalTabs().size < MAX_NORMAL_TABS
        TabMode.PRIVATE, TabMode.GUEST -> tabs.count { it.mode != TabMode.NORMAL } < MAX_EPHEMERAL_TABS
    }
    fun create(mode: TabMode = TabMode.NORMAL, url: String = "nova://home", title: String = "New tab"): BrowserTab {
        require(canCreate(mode)) {
            if (mode == TabMode.NORMAL) "Maximum of $MAX_NORMAL_TABS normal tabs reached"
            else "Maximum of $MAX_EPHEMERAL_TABS Private/Guest tabs reached"
        }
        val tab = BrowserTab(url = url, title = title, mode = mode); tabs.add(tab); activeTabId = tab.id; return tab
    }

    companion object { const val MAX_NORMAL_TABS = 50; const val MAX_EPHEMERAL_TABS = 2 }
    fun select(id: String): Boolean {
        val index = tabs.indexOfFirst { it.id == id }; if (index < 0) return false
        tabs[index] = tabs[index].copy(lastAccessedAt = maxOf(System.currentTimeMillis(), tabs[index].lastAccessedAt)); activeTabId = id; return true
    }
    fun update(id: String, transform: (BrowserTab) -> BrowserTab): BrowserTab? {
        val index = tabs.indexOfFirst { it.id == id }; if (index < 0) return null
        val previous = tabs[index]
        return transform(previous).copy(
            lastAccessedAt = maxOf(System.currentTimeMillis(), previous.lastAccessedAt + 1L)
        ).also { tabs[index] = it }
    }
    fun rename(id: String, title: String): Boolean {
        val clean = title.trim().take(160); if (clean.isEmpty()) return false
        return update(id) { it.copy(title = clean) } != null
    }
    fun setGroup(id: String, name: String?): Boolean = update(id) {
        it.copy(groupName = name?.trim()?.take(80)?.takeIf { value -> value.isNotEmpty() })
    } != null
    fun setWorkspace(id: String, name: String): Boolean {
        val clean = name.trim().take(80); if (clean.isEmpty()) return false
        return update(id) { it.copy(workspace = clean) } != null
    }
    fun close(id: String): BrowserTab? {
        val index = tabs.indexOfFirst { it.id == id }; if (index < 0) return active()
        tabs.removeAt(index)
        if (activeTabId == id) activeTabId = tabs.getOrNull(index.coerceAtMost(tabs.lastIndex))?.id ?: tabs.lastOrNull()?.id
        return active()
    }
    fun normalTabs(): List<BrowserTab> = tabs.filter { it.mode == TabMode.NORMAL }
}
