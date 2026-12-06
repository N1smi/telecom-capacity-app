import java.util.ArrayDeque
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class AnalysisResult(
    val optimisticPairFlow: Double,
    val optimisticSingleNodeMax: Double,
    val optimisticAvgPairFlow: Double,
    val pessimisticFlowPerPair: Double,
    val pessimisticPerNode: Double,
    val pessimisticTotalNetwork: Double,
    val realisticFlowPerPair: Double,
    val realisticPerNode: Double,
    val realisticTotalNetwork: Double,
    val reachablePairs: Int,
    val totalPairs: Int,
    val bottleneckItems: List<String>,
    val bottleneckNodeIds: Set<Int>,
    val bottleneckEdgeIds: Set<Int>,
    val edgeUtilizations: Map<Int, Double>,
    val optimisticEdgeFlows: Map<Int, Double>
)

object NetworkAnalyzer {

    private const val EPS = 1e-9

    fun analyze(
        graph: NetworkGraph,
        sourceId: Int,
        targetId: Int,
        activeRatio: Double,
        efficiency: Double
    ): AnalysisResult {
        if (graph.nodes.size < 2) {
            return AnalysisResult(
                0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
                0, 0, emptyList(), emptySet(), emptySet(),
                emptyMap(), emptyMap()
            )
        }

        val srcNode = graph.getNode(sourceId) ?: graph.nodes.first()
        val dstNode = graph.getNode(targetId)?.takeIf { it.id != srcNode.id }
            ?: graph.nodes.first { it.id != srcNode.id }

        val n = graph.nodes.size
        val idToIdx = HashMap<Int, Int>(n)
        graph.nodes.forEachIndexed { idx, node -> idToIdx[node.id] = idx }

        val totalV = 2 * n
        val maxE = 2 * n + 4 * graph.edges.size
        val head = IntArray(totalV) { -1 }
        val to = IntArray(maxE)
        val next = IntArray(maxE)
        val initCap = DoubleArray(maxE)
        val curCap = DoubleArray(maxE)
        var edgeCount = 0

        fun addDirEdge(u: Int, v: Int, cap: Double): Int {
            val idx = edgeCount
            to[edgeCount] = v
            initCap[edgeCount] = cap
            next[edgeCount] = head[u]
            head[u] = edgeCount++
            to[edgeCount] = u
            initCap[edgeCount] = 0.0
            next[edgeCount] = head[v]
            head[v] = edgeCount++
            return idx
        }

        for (i in 0 until n) {
            addDirEdge(2 * i, 2 * i + 1, graph.nodes[i].capacity)
        }

        val edgeIdxUV = IntArray(graph.edges.size) { -1 }
        val edgeIdxVU = IntArray(graph.edges.size) { -1 }
        graph.edges.forEachIndexed { eIdx, e ->
            val u = idToIdx[e.fromId]
            val v = idToIdx[e.toId]
            if (u != null && v != null) {
                edgeIdxUV[eIdx] = addDirEdge(2 * u + 1, 2 * v, e.capacity)
                edgeIdxVU[eIdx] = addDirEdge(2 * v + 1, 2 * u, e.capacity)
            }
        }

        val visited = IntArray(totalV)
        val parentV = IntArray(totalV)
        val parentE = IntArray(totalV)
        val bfsQueue = IntArray(totalV)
        var token = 0

        fun runMaxFlow(sIdx: Int, tIdx: Int): Double {
            System.arraycopy(initCap, 0, curCap, 0, edgeCount)
            if (sIdx == tIdx) return 0.0
            val src = 2 * sIdx
            val sink = 2 * tIdx + 1
            var maxFlow = 0.0

            while (true) {
                token++
                var qHead = 0
                var qTail = 0
                bfsQueue[qTail++] = src
                visited[src] = token
                var found = false

                while (qHead < qTail) {
                    val u = bfsQueue[qHead++]
                    var e = head[u]
                    while (e != -1) {
                        if (curCap[e] > EPS) {
                            val v = to[e]
                            if (visited[v] != token) {
                                visited[v] = token
                                parentV[v] = u
                                parentE[v] = e
                                if (v == sink) {
                                    found = true
                                    break
                                }
                                bfsQueue[qTail++] = v
                            }
                        }
                        e = next[e]
                    }
                    if (found) break
                }

                if (!found) break

                var pathFlow = Double.POSITIVE_INFINITY
                var v = sink
                while (v != src) {
                    val pe = parentE[v]
                    if (curCap[pe] < pathFlow) pathFlow = curCap[pe]
                    v = parentV[v]
                }

                v = sink
                while (v != src) {
                    val pe = parentE[v]
                    curCap[pe] -= pathFlow
                    curCap[pe xor 1] += pathFlow
                    v = parentV[v]
                }

                maxFlow += pathFlow
            }
            return maxFlow
        }

        val sIdx = idToIdx[srcNode.id] ?: 0
        val tIdx = idToIdx[dstNode.id] ?: 1
        val optPairFlow = runMaxFlow(sIdx, tIdx)

        val optEdgeFlows = HashMap<Int, Double>(graph.edges.size)
        graph.edges.forEachIndexed { eIdx, e ->
            val idxUV = edgeIdxUV[eIdx]
            val idxVU = edgeIdxVU[eIdx]
            if (idxUV >= 0 && idxVU >= 0) {
                val fUV = max(0.0, initCap[idxUV] - curCap[idxUV])
                val fVU = max(0.0, initCap[idxVU] - curCap[idxVU])
                optEdgeFlows[e.id] = abs(fUV - fVU)
            }
        }

        val incidentSum = graph.edges
            .filter { it.fromId == srcNode.id || it.toId == srcNode.id }
            .sumOf { it.capacity }
        val optSingleNodeMax = min(srcNode.capacity, incidentSum)

        var pairFlowSum = 0.0
        var totalPairs = 0
        for (i in 0 until n) {
            for (j in i + 1 until n) {
                pairFlowSum += runMaxFlow(i, j)
                totalPairs++
            }
        }
        val optAvgPairFlow = if (totalPairs > 0) pairFlowSum / totalPairs else 0.0

        val adj = HashMap<Int, MutableList<Pair<Int, Int>>>(n)
        graph.nodes.forEach { adj[it.id] = mutableListOf() }
        for (e in graph.edges) {
            adj[e.fromId]?.add(e.toId to e.id)
            adj[e.toId]?.add(e.fromId to e.id)
        }

        val edgeLoadCount = HashMap<Int, Int>(graph.edges.size)
        val nodeLoadCount = HashMap<Int, Int>(n)
        graph.edges.forEach { edgeLoadCount[it.id] = 0 }
        graph.nodes.forEach { nodeLoadCount[it.id] = 0 }

        var reachablePairs = 0

        for (i in 0 until n) {
            val startId = graph.nodes[i].id
            val parentNode = HashMap<Int, Int>(n)
            val parentEdge = HashMap<Int, Int>(n)
            val queue = ArrayDeque<Int>()
            queue.add(startId)
            parentNode[startId] = startId

            while (queue.isNotEmpty()) {
                val curr = queue.removeFirst()
                for ((nextId, edgeId) in adj[curr].orEmpty()) {
                    if (!parentNode.containsKey(nextId)) {
                        parentNode[nextId] = curr
                        parentEdge[nextId] = edgeId
                        queue.add(nextId)
                    }
                }
            }

            for (j in i + 1 until n) {
                val endId = graph.nodes[j].id
                if (!parentNode.containsKey(endId)) continue
                reachablePairs++

                var curr = endId
                nodeLoadCount[curr] = (nodeLoadCount[curr] ?: 0) + 1
                while (curr != startId) {
                    val eId = parentEdge[curr]!!
                    edgeLoadCount[eId] = (edgeLoadCount[eId] ?: 0) + 1
                    curr = parentNode[curr]!!
                    nodeLoadCount[curr] = (nodeLoadCount[curr] ?: 0) + 1
                }
            }
        }

        var pessFlowPerPair = Double.POSITIVE_INFINITY
        var realFlowPerPair = Double.POSITIVE_INFINITY

        if (reachablePairs > 0) {
            for (e in graph.edges) {
                val k = edgeLoadCount[e.id] ?: 0
                if (k > 0) {
                    pessFlowPerPair = min(pessFlowPerPair, e.capacity / k)
                    val realK = max(1.0, k * activeRatio)
                    realFlowPerPair = min(realFlowPerPair, (e.capacity / realK) * efficiency)
                }
            }
            for (node in graph.nodes) {
                val k = nodeLoadCount[node.id] ?: 0
                if (k > 0) {
                    pessFlowPerPair = min(pessFlowPerPair, node.capacity / k)
                    val realK = max(1.0, k * activeRatio)
                    realFlowPerPair = min(realFlowPerPair, (node.capacity / realK) * efficiency)
                }
            }
        } else {
            pessFlowPerPair = 0.0
            realFlowPerPair = 0.0
        }

        val bottleneckNodeIds = mutableSetOf<Int>()
        val bottleneckEdgeIds = mutableSetOf<Int>()
        val bottleneckNames = mutableListOf<String>()
        val edgeUtils = HashMap<Int, Double>(graph.edges.size)

        for (e in graph.edges) {
            val k = edgeLoadCount[e.id] ?: 0
            val util = if (k > 0 && e.capacity > 0) (k * pessFlowPerPair) / e.capacity else 0.0
            edgeUtils[e.id] = util.coerceIn(0.0, 1.0)
            if (k > 0 && abs(e.capacity / k - pessFlowPerPair) < 1e-5) {
                bottleneckEdgeIds.add(e.id)
                val uName = graph.getNode(e.fromId)?.name ?: "${e.fromId}"
                val vName = graph.getNode(e.toId)?.name ?: "${e.toId}"
                bottleneckNames.add("Линия $uName–$vName (C=${fmt(e.capacity)}, потоков=$k)")
            }
        }

        for (node in graph.nodes) {
            val k = nodeLoadCount[node.id] ?: 0
            if (k > 0 && abs(node.capacity / k - pessFlowPerPair) < 1e-5) {
                bottleneckNodeIds.add(node.id)
                bottleneckNames.add("Узел ${node.name} (C=${fmt(node.capacity)}, потоков=$k)")
            }
        }

        val avgConnectionsPerNode = if (n > 0) (2.0 * reachablePairs) / n else 0.0
        val pessPerNode = pessFlowPerPair * avgConnectionsPerNode
        val pessTotal = pessFlowPerPair * reachablePairs

        val realActivePairs = max(1.0, reachablePairs * activeRatio)
        val realPerNode = realFlowPerPair * max(1.0, avgConnectionsPerNode * activeRatio)
        val realTotal = realFlowPerPair * realActivePairs

        return AnalysisResult(
            optimisticPairFlow = optPairFlow,
            optimisticSingleNodeMax = optSingleNodeMax,
            optimisticAvgPairFlow = optAvgPairFlow,
            pessimisticFlowPerPair = pessFlowPerPair,
            pessimisticPerNode = pessPerNode,
            pessimisticTotalNetwork = pessTotal,
            realisticFlowPerPair = realFlowPerPair,
            realisticPerNode = realPerNode,
            realisticTotalNetwork = realTotal,
            reachablePairs = reachablePairs,
            totalPairs = totalPairs,
            bottleneckItems = bottleneckNames,
            bottleneckNodeIds = bottleneckNodeIds,
            bottleneckEdgeIds = bottleneckEdgeIds,
            edgeUtilizations = edgeUtils,
            optimisticEdgeFlows = optEdgeFlows
        )
    }

    private fun fmt(value: Double): String = String.format(Locale.US, "%.2f", value)
}
