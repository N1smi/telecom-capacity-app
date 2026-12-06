import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.random.Random

data class NetNode(
    val id: Int,
    var name: String,
    var x: Double,
    var y: Double,
    var capacity: Double
)

data class NetEdge(
    val id: Int,
    val fromId: Int,
    val toId: Int,
    var capacity: Double
)

class NetworkGraph {
    val nodes = mutableListOf<NetNode>()
    val edges = mutableListOf<NetEdge>()

    private var nextNodeId = 1
    private var nextEdgeId = 1

    fun clear() {
        nodes.clear()
        edges.clear()
        nextNodeId = 1
        nextEdgeId = 1
    }

    fun getNode(id: Int): NetNode? = nodes.find { it.id == id }

    fun getEdge(id: Int): NetEdge? = edges.find { it.id == id }

    fun degree(nodeId: Int): Int =
        edges.count { it.fromId == nodeId || it.toId == nodeId }

    fun addNode(x: Double, y: Double, capacity: Double = 500.0, customName: String? = null): NetNode {
        val id = nextNodeId++
        val node = NetNode(id, customName ?: "U$id", x, y, capacity)
        nodes.add(node)
        return node
    }

    fun addEdge(fromId: Int, toId: Int, capacity: Double = 200.0): NetEdge? {
        if (fromId == toId) return null
        val exists = edges.any {
            (it.fromId == fromId && it.toId == toId) || (it.fromId == toId && it.toId == fromId)
        }
        if (exists) return null
        val edge = NetEdge(nextEdgeId++, fromId, toId, capacity)
        edges.add(edge)
        return edge
    }

    fun removeNode(nodeId: Int) {
        nodes.removeAll { it.id == nodeId }
        edges.removeAll { it.fromId == nodeId || it.toId == nodeId }
    }

    fun removeEdge(edgeId: Int) {
        edges.removeAll { it.id == edgeId }
    }

    fun generateDegree3Topology(nodeCount: Int, canvasWidth: Double, canvasHeight: Double) {
        clear()
        val n = nodeCount.coerceIn(6, 100)
        val innerCount = n / 2
        val outerCount = n - innerCount

        val cx = canvasWidth / 2.0
        val cy = canvasHeight / 2.0
        val baseOuter = minOf(canvasWidth, canvasHeight) * 0.39
        val minInner = (innerCount * 85.0) / (2.0 * PI)
        val rInner = max(baseOuter * 0.52, minInner)
        val rOuter = max(baseOuter, rInner * 1.45)

        val rng = Random(System.currentTimeMillis())
        val nodeCaps = listOf(400.0, 500.0, 600.0, 750.0, 800.0)
        val edgeCaps = listOf(100.0, 150.0, 200.0, 250.0, 300.0)

        val outerIds = mutableListOf<Int>()
        for (i in 0 until outerCount) {
            val angle = -PI / 2.0 + 2.0 * PI * i / outerCount
            val node = addNode(
                x = cx + rOuter * cos(angle),
                y = cy + rOuter * sin(angle),
                capacity = nodeCaps[rng.nextInt(nodeCaps.size)]
            )
            outerIds.add(node.id)
        }

        val innerIds = mutableListOf<Int>()
        for (i in 0 until innerCount) {
            val angle = -PI / 2.0 + 2.0 * PI * i / innerCount
            val node = addNode(
                x = cx + rInner * cos(angle),
                y = cy + rInner * sin(angle),
                capacity = nodeCaps[rng.nextInt(nodeCaps.size)]
            )
            innerIds.add(node.id)
        }

        for (i in 0 until outerCount) {
            addEdge(outerIds[i], outerIds[(i + 1) % outerCount], edgeCaps[rng.nextInt(edgeCaps.size)])
        }
        for (i in 0 until innerCount) {
            addEdge(innerIds[i], innerIds[(i + 1) % innerCount], edgeCaps[rng.nextInt(edgeCaps.size)])
        }
        for (i in 0 until innerCount) {
            addEdge(outerIds[i], innerIds[i], edgeCaps[rng.nextInt(edgeCaps.size)])
        }
    }

    fun toJson(): String {
        val sb = StringBuilder()
        sb.appendLine("{")
        sb.appendLine("  \"nodes\": [")
        nodes.forEachIndexed { idx, n ->
            val comma = if (idx < nodes.lastIndex) "," else ""
            val safeName = n.name.replace("\"", "")
            sb.appendLine(
                String.format(
                    Locale.US,
                    "    {\"id\": %d, \"name\": \"%s\", \"x\": %.1f, \"y\": %.1f, \"capacity\": %.2f}%s",
                    n.id, safeName, n.x, n.y, n.capacity, comma
                )
            )
        }
        sb.appendLine("  ],")
        sb.appendLine("  \"edges\": [")
        edges.forEachIndexed { idx, e ->
            val comma = if (idx < edges.lastIndex) "," else ""
            sb.appendLine(
                String.format(
                    Locale.US,
                    "    {\"id\": %d, \"fromId\": %d, \"toId\": %d, \"capacity\": %.2f}%s",
                    e.id, e.fromId, e.toId, e.capacity, comma
                )
            )
        }
        sb.appendLine("  ]")
        sb.appendLine("}")
        return sb.toString()
    }

    fun loadFromJson(json: String) {
        val nodesSection = Regex("\"nodes\"\\s*:\\s*\\[(.*?)\\]", RegexOption.DOT_MATCHES_ALL)
            .find(json)?.groupValues?.get(1) ?: error("В файле не найден массив nodes")
        val edgesSection = Regex("\"edges\"\\s*:\\s*\\[(.*?)\\]", RegexOption.DOT_MATCHES_ALL)
            .find(json)?.groupValues?.get(1) ?: error("В файле не найден массив edges")

        val loadedNodes = mutableListOf<NetNode>()
        val objRegex = Regex("\\{([^}]*)\\}")

        for (match in objRegex.findAll(nodesSection)) {
            val block = match.groupValues[1]
            val id = extractInt(block, "id")
            val name = extractString(block, "name")
            val x = extractDouble(block, "x")
            val y = extractDouble(block, "y")
            val cap = extractDouble(block, "capacity")
            loadedNodes.add(NetNode(id, name, x, y, cap))
        }

        val loadedEdges = mutableListOf<NetEdge>()
        for (match in objRegex.findAll(edgesSection)) {
            val block = match.groupValues[1]
            val id = extractInt(block, "id")
            val fromId = extractInt(block, "fromId")
            val toId = extractInt(block, "toId")
            val cap = extractDouble(block, "capacity")
            loadedEdges.add(NetEdge(id, fromId, toId, cap))
        }

        clear()
        nodes.addAll(loadedNodes)
        edges.addAll(loadedEdges)
        nextNodeId = (nodes.maxOfOrNull { it.id } ?: 0) + 1
        nextEdgeId = (edges.maxOfOrNull { it.id } ?: 0) + 1
    }

    private fun extractInt(block: String, key: String): Int =
        Regex("\"$key\"\\s*:\\s*(-?\\d+)").find(block)?.groupValues?.get(1)?.toInt()
            ?: error("Отсутствует целое поле $key")

    private fun extractDouble(block: String, key: String): Double =
        Regex("\"$key\"\\s*:\\s*(-?\\d+(?:\\.\\d+)?)").find(block)?.groupValues?.get(1)?.toDouble()
            ?: error("Отсутствует числовое поле $key")

    private fun extractString(block: String, key: String): String =
        Regex("\"$key\"\\s*:\\s*\"([^\"]*)\"").find(block)?.groupValues?.get(1)
            ?: error("Отсутствует строковое поле $key")
}
