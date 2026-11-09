package com.munshi_ai.analytics

/** Frequent itemsets and how many baskets contain each. Keys are sorted ascending item lists. */
internal class FrequentItemsets(val basketCount: Int, val support: Map<List<Int>, Int>)

/**
 * FP-Growth frequent itemset mining (Han, Pei & Yin): builds a compact prefix tree of the baskets and mines it
 * recursively through conditional pattern bases, without generating candidate sets.
 * Itemsets are limited to [maxLen] items; a shop with a few thousand baskets finishes in milliseconds.
 */
internal object FpGrowth {

    private class Node(val item: Int, var count: Int, val parent: Node?) {
        val children = HashMap<Int, Node>()
        var link: Node? = null
    }

    private class Tree {
        val root = Node(-1, 0, null)
        val head = HashMap<Int, Node>()
        private val tail = HashMap<Int, Node>()
        val itemCount = HashMap<Int, Int>()

        /** Adds a path (already in the global item order) with the given weight. */
        fun insert(path: List<Int>, count: Int) {
            var node = root
            for (item in path) {
                var child = node.children[item]
                if (child == null) {
                    child = Node(item, 0, node)
                    node.children[item] = child
                    val t = tail[item]
                    if (t == null) head[item] = child else t.link = child
                    tail[item] = child
                }
                child.count += count
                itemCount[item] = (itemCount[item] ?: 0) + count
                node = child
            }
        }
    }

    fun mine(baskets: List<IntArray>, minCount: Int, maxLen: Int = 3): FrequentItemsets {
        val result = HashMap<List<Int>, Int>()
        val counts = HashMap<Int, Int>()
        for (b in baskets) for (item in b.distinct()) counts[item] = (counts[item] ?: 0) + 1
        val frequent = counts.filter { it.value >= minCount }
        if (frequent.isEmpty()) return FrequentItemsets(baskets.size, result)

        // global order: most frequent first, ties by item id (any fixed order works)
        val order = frequent.keys.sortedWith(compareByDescending<Int> { frequent.getValue(it) }.thenBy { it })
        val rank = HashMap<Int, Int>()
        order.forEachIndexed { i, item -> rank[item] = i }

        val tree = Tree()
        for (b in baskets) {
            val path = b.distinct().filter { it in rank }.sortedBy { rank.getValue(it) }
            if (path.isNotEmpty()) tree.insert(path, 1)
        }
        grow(tree, emptyList(), minCount, maxLen, result)
        return FrequentItemsets(baskets.size, result)
    }

    private fun grow(tree: Tree, suffix: List<Int>, minCount: Int, maxLen: Int, out: MutableMap<List<Int>, Int>) {
        for ((item, count) in tree.itemCount) {
            if (count < minCount) continue
            val itemset = (suffix + item).sorted()
            out[itemset] = count
            if (itemset.size >= maxLen) continue

            // conditional pattern base: the prefix path above every node of this item, weighted by that node's count
            val paths = ArrayList<Pair<List<Int>, Int>>()
            var node = tree.head[item]
            while (node != null) {
                val path = ArrayList<Int>()
                var up = node.parent
                while (up != null && up.item != -1) {
                    path += up.item
                    up = up.parent
                }
                if (path.isNotEmpty()) paths += Pair(path.asReversed().toList(), node.count)
                node = node.link
            }
            if (paths.isEmpty()) continue

            val conditionalCounts = HashMap<Int, Int>()
            for ((path, c) in paths) for (i in path) conditionalCounts[i] = (conditionalCounts[i] ?: 0) + c
            val keep = conditionalCounts.filter { it.value >= minCount }.keys
            if (keep.isEmpty()) continue

            val conditional = Tree()
            for ((path, c) in paths) {
                val filtered = path.filter { it in keep }
                if (filtered.isNotEmpty()) conditional.insert(filtered, c)
            }
            grow(conditional, itemset, minCount, maxLen, out)
        }
    }
}

/** One association rule: baskets with [antecedent] often also contain [consequent]. */
internal class Rule(
    val antecedent: List<Int>,
    val consequent: Int,
    /** Share of all baskets that contain the whole combination. */
    val support: Double,
    /** Of the baskets containing the antecedent, the share that also contain the consequent. */
    val confidence: Double,
    /** Confidence divided by the consequent's overall popularity; above 1 means a real affinity. */
    val lift: Double,
)

internal object Rules {
    /** Rules with a single consequent from the mined itemsets, filtered by confidence and lift. */
    fun from(fi: FrequentItemsets, minConfidence: Double, minLift: Double): List<Rule> {
        val n = fi.basketCount.toDouble()
        val rules = ArrayList<Rule>()
        for ((set, count) in fi.support) {
            if (set.size < 2) continue
            for (consequent in set) {
                val antecedent = set.filter { it != consequent }
                val antecedentCount = fi.support[antecedent] ?: continue
                val consequentCount = fi.support[listOf(consequent)] ?: continue
                val confidence = count.toDouble() / antecedentCount
                val lift = confidence / (consequentCount / n)
                if (confidence >= minConfidence && lift >= minLift) {
                    rules += Rule(antecedent, consequent, count / n, confidence, lift)
                }
            }
        }
        return rules
    }
}
