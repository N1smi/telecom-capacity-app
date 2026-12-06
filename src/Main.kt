import java.awt.BasicStroke
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Cursor
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.GridLayout
import java.awt.Rectangle
import java.awt.RenderingHints
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.geom.Line2D
import java.io.File
import java.util.Locale
import javax.swing.BorderFactory
import javax.swing.Box
import javax.swing.BoxLayout
import javax.swing.JButton
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JFileChooser
import javax.swing.JFrame
import javax.swing.JLabel
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JSlider
import javax.swing.JSpinner
import javax.swing.JTextField
import javax.swing.Scrollable
import javax.swing.SpinnerNumberModel
import javax.swing.SwingUtilities
import javax.swing.ToolTipManager
import javax.swing.UIManager
import javax.swing.border.EmptyBorder
import javax.swing.filechooser.FileNameExtensionFilter
import kotlin.math.hypot

enum class EditMode(val label: String) {
    SELECT_DRAG("Выбор / Перетаскивание"),
    ADD_NODE("Добавить узел (клик)"),
    ADD_EDGE("Соединить 2 узла"),
    DELETE("Удалить узел / линию");

    override fun toString(): String = label
}

enum class VisualMode(val label: String) {
    BOTTLENECKS("Узкие места"),
    OPTIMISTIC_FLOW("Оптимистичный поток (S → T)");

    override fun toString(): String = label
}

class TelecomMainWindow : JFrame("Оценка пропускной способности телекоммуникационной сети") {

    private val graph = NetworkGraph()
    private var lastResult: AnalysisResult? = null

    private var editMode = EditMode.SELECT_DRAG
    private var visualMode = VisualMode.BOTTLENECKS

    private var selectedNodeId: Int? = null
    private var selectedEdgeId: Int? = null
    private var pendingEdgeStartId: Int? = null

    private var sourceNodeId: Int = 1
    private var targetNodeId: Int = 2

    private val graphPanel = GraphCanvas()

    private val selectedInfoLabel = JLabel("Элемент не выбран")
    private val nameField = JTextField(10)
    private val capacityField = JTextField(10)
    private val setSourceBtn = JButton("Сделать источником (S)")
    private val setTargetBtn = JButton("Сделать приёмником (T)")
    private val pairLabel = JLabel("Пара для оптим.: U1 → U2")

    private val activeSlider = JSlider(10, 100, 40)
    private val activeLabel = JLabel("Доля активных связей (реал.): 40%")
    private val efficiencySlider = JSlider(50, 100, 85)
    private val efficiencyLabel = JLabel("КПД протокола (реал.): 85%")

    private val resultsPanel = object : JPanel(), Scrollable {
        override fun getPreferredScrollableViewportSize(): Dimension = preferredSize
        override fun getScrollableUnitIncrement(visibleRect: Rectangle, orientation: Int, direction: Int): Int = 16
        override fun getScrollableBlockIncrement(visibleRect: Rectangle, orientation: Int, direction: Int): Int = 64
        override fun getScrollableTracksViewportWidth(): Boolean = true
        override fun getScrollableTracksViewportHeight(): Boolean = false
    }

    init {
        defaultCloseOperation = EXIT_ON_CLOSE
        minimumSize = Dimension(1140, 720)
        layout = BorderLayout(8, 8)

        ToolTipManager.sharedInstance().apply {
            initialDelay = 120
            dismissDelay = 20000
            reshowDelay = 60
        }

        resultsPanel.layout = BoxLayout(resultsPanel, BoxLayout.Y_AXIS)
        resultsPanel.background = Color.WHITE
        resultsPanel.border = EmptyBorder(6, 8, 8, 8)

        add(buildTopToolbar(), BorderLayout.NORTH)
        add(graphPanel, BorderLayout.CENTER)
        add(buildRightPanel(), BorderLayout.EAST)

        graph.generateDegree3Topology(10, 740.0, 600.0)
        graphPanel.fitGraphToView()
        syncSourceTarget()
        recalculate()

        pack()
        setLocationRelativeTo(null)
    }

    private fun buildTopToolbar(): JPanel {
        val bar = JPanel(FlowLayout(FlowLayout.LEFT, 8, 6))
        bar.border = BorderFactory.createMatteBorder(0, 0, 1, 0, Color(210, 210, 210))

        val countSpinner = JSpinner(SpinnerNumberModel(10, 6, 100, 1))
        val genBtn = JButton("Сгенерировать (степень 3)")
        genBtn.addActionListener {
            val count = countSpinner.value as Int
            val w = graphPanel.width.takeIf { it > 200 }?.toDouble() ?: 740.0
            val h = graphPanel.height.takeIf { it > 200 }?.toDouble() ?: 600.0
            graph.generateDegree3Topology(count, w, h)
            clearSelection()
            graphPanel.fitGraphToView()
            syncSourceTarget()
            recalculate()
        }

        val loadBtn = JButton("Загрузить JSON")
        loadBtn.addActionListener { loadTopology() }

        val saveBtn = JButton("Сохранить JSON")
        saveBtn.addActionListener { saveTopology() }

        val clearBtn = JButton("Очистить")
        clearBtn.addActionListener {
            graph.clear()
            clearSelection()
            graphPanel.resetView()
            lastResult = null
            showEmptyResults("Граф очищен. Добавьте узлы или сгенерируйте топологию.")
            graphPanel.repaint()
        }

        val modeCombo = JComboBox(EditMode.entries.toTypedArray())
        modeCombo.addActionListener {
            editMode = modeCombo.selectedItem as EditMode
            pendingEdgeStartId = null
            graphPanel.repaint()
        }

        bar.add(JLabel("Узлов:"))
        bar.add(countSpinner)
        bar.add(genBtn)
        bar.add(loadBtn)
        bar.add(saveBtn)
        bar.add(clearBtn)
        bar.add(JLabel("Режим:"))
        bar.add(modeCombo)
        return bar
    }

    private fun buildRightPanel(): JPanel {
        val right = JPanel()
        right.layout = BoxLayout(right, BoxLayout.Y_AXIS)
        right.preferredSize = Dimension(390, 660)
        right.border = EmptyBorder(6, 4, 8, 8)

        val editorBox = JPanel()
        editorBox.layout = BoxLayout(editorBox, BoxLayout.Y_AXIS)
        editorBox.border = BorderFactory.createCompoundBorder(
            BorderFactory.createTitledBorder("Параметры узла / линии"),
            EmptyBorder(2, 6, 6, 6)
        )
        editorBox.alignmentX = LEFT_ALIGNMENT

        selectedInfoLabel.alignmentX = LEFT_ALIGNMENT
        editorBox.add(selectedInfoLabel)
        editorBox.add(Box.createVerticalStrut(6))

        nameField.addActionListener { applySelectedChanges() }
        capacityField.addActionListener { applySelectedChanges() }

        val fieldsGrid = JPanel(GridLayout(2, 2, 6, 4))
        fieldsGrid.alignmentX = LEFT_ALIGNMENT
        fieldsGrid.add(JLabel("Имя узла:"))
        fieldsGrid.add(nameField)
        fieldsGrid.add(JLabel("Пропуск. спос. (Мбит/с):"))
        fieldsGrid.add(capacityField)
        fieldsGrid.maximumSize = Dimension(Int.MAX_VALUE, 56)
        editorBox.add(fieldsGrid)
        editorBox.add(Box.createVerticalStrut(6))

        val applyBtn = JButton("Применить параметры")
        applyBtn.alignmentX = LEFT_ALIGNMENT
        applyBtn.addActionListener { applySelectedChanges() }
        editorBox.add(applyBtn)
        editorBox.add(Box.createVerticalStrut(6))

        val stPanel = JPanel(GridLayout(1, 2, 6, 0))
        stPanel.alignmentX = LEFT_ALIGNMENT
        stPanel.maximumSize = Dimension(Int.MAX_VALUE, 30)
        setSourceBtn.addActionListener {
            selectedNodeId?.let { id ->
                if (id != targetNodeId) {
                    sourceNodeId = id
                    updatePairLabel()
                    recalculate()
                }
            }
        }
        setTargetBtn.addActionListener {
            selectedNodeId?.let { id ->
                if (id != sourceNodeId) {
                    targetNodeId = id
                    updatePairLabel()
                    recalculate()
                }
            }
        }
        stPanel.add(setSourceBtn)
        stPanel.add(setTargetBtn)
        editorBox.add(stPanel)

        val calcBox = JPanel()
        calcBox.layout = BoxLayout(calcBox, BoxLayout.Y_AXIS)
        calcBox.border = BorderFactory.createCompoundBorder(
            BorderFactory.createTitledBorder("Настройки расчёта"),
            EmptyBorder(4, 6, 8, 6)
        )
        calcBox.alignmentX = LEFT_ALIGNMENT

        pairLabel.alignmentX = LEFT_ALIGNMENT
        calcBox.add(pairLabel)
        calcBox.add(Box.createVerticalStrut(4))

        activeLabel.alignmentX = LEFT_ALIGNMENT
        activeSlider.alignmentX = LEFT_ALIGNMENT
        activeSlider.addChangeListener {
            activeLabel.text = "Доля активных связей (реал.): ${activeSlider.value}%"
            recalculate()
        }
        calcBox.add(activeLabel)
        calcBox.add(activeSlider)

        efficiencyLabel.alignmentX = LEFT_ALIGNMENT
        efficiencySlider.alignmentX = LEFT_ALIGNMENT
        efficiencySlider.addChangeListener {
            efficiencyLabel.text = "КПД протокола (реал.): ${efficiencySlider.value}%"
            recalculate()
        }
        calcBox.add(efficiencyLabel)
        calcBox.add(efficiencySlider)

        val visCombo = JComboBox(VisualMode.entries.toTypedArray())
        visCombo.alignmentX = LEFT_ALIGNMENT
        visCombo.maximumSize = Dimension(Int.MAX_VALUE, 28)
        visCombo.addActionListener {
            visualMode = visCombo.selectedItem as VisualMode
            graphPanel.repaint()
        }
        calcBox.add(JLabel("Подсветка на графе:").apply { alignmentX = LEFT_ALIGNMENT })
        calcBox.add(Box.createVerticalStrut(3))
        calcBox.add(visCombo)

        val scroll = JScrollPane(
            resultsPanel,
            JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,
            JScrollPane.HORIZONTAL_SCROLLBAR_NEVER
        )
        scroll.alignmentX = LEFT_ALIGNMENT
        scroll.border = BorderFactory.createTitledBorder("Результаты расчёта")
        scroll.viewport.background = Color.WHITE

        right.add(editorBox)
        right.add(Box.createVerticalStrut(6))
        right.add(calcBox)
        right.add(Box.createVerticalStrut(6))
        right.add(scroll)

        updateEditorPanel()
        return right
    }

    private fun fmt(value: Double): String = String.format(Locale.US, "%.2f", value)

    private fun wrapTooltip(title: String, body: String): String =
        "<html><div style='width:270px; padding:4px; font-family:Segoe UI; font-size:11px; color:#222222;'>" +
                "<b>$title</b><br><span style='color:#444444;'>$body</span></div></html>"

    private fun showEmptyResults(message: String) {
        resultsPanel.removeAll()
        val lbl = JLabel("<html><div style='width:310px;'>$message</div></html>")
        lbl.font = Font("Segoe UI", Font.PLAIN, 12)
        lbl.foreground = Color(90, 90, 90)
        lbl.alignmentX = LEFT_ALIGNMENT
        resultsPanel.add(lbl)
        resultsPanel.revalidate()
        resultsPanel.repaint()
    }

    private fun addSectionHeader(
        title: String,
        subtitle: String? = null,
        topGap: Int = 8,
        tooltipTitle: String? = null,
        tooltipBody: String? = null
    ) {
        if (topGap > 0) resultsPanel.add(Box.createVerticalStrut(topGap))
        val header = JPanel(BorderLayout())
        header.background = Color.WHITE
        header.alignmentX = LEFT_ALIGNMENT
        header.border = BorderFactory.createCompoundBorder(
            BorderFactory.createMatteBorder(0, 0, 1, 0, Color(224, 224, 224)),
            EmptyBorder(2, 4, 3, 4)
        )

        val titleLbl = JLabel(title)
        titleLbl.font = Font("Segoe UI", Font.BOLD, 11)
        titleLbl.foreground = Color(30, 30, 30)
        header.add(titleLbl, BorderLayout.WEST)

        var subLbl: JLabel? = null
        if (subtitle != null) {
            subLbl = JLabel(subtitle)
            subLbl.font = Font("Segoe UI", Font.PLAIN, 10)
            subLbl.foreground = Color(115, 115, 115)
            header.add(subLbl, BorderLayout.EAST)
        }

        if (tooltipTitle != null && tooltipBody != null) {
            val tip = wrapTooltip(tooltipTitle, tooltipBody)
            val hoverBg = Color(242, 242, 242)
            val handCursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            val hoverAdapter = object : MouseAdapter() {
                override fun mouseEntered(e: MouseEvent) {
                    header.background = hoverBg
                }

                override fun mouseExited(e: MouseEvent) {
                    val pt = SwingUtilities.convertPoint(e.component, e.point, header)
                    if (!header.contains(pt)) {
                        header.background = Color.WHITE
                    }
                }
            }

            val targets = mutableListOf<JComponent>(header, titleLbl)
            if (subLbl != null) targets.add(subLbl)
            for (comp in targets) {
                comp.toolTipText = tip
                comp.cursor = handCursor
                comp.addMouseListener(hoverAdapter)
            }
        }

        header.maximumSize = Dimension(Int.MAX_VALUE, 24)
        resultsPanel.add(header)
        resultsPanel.add(Box.createVerticalStrut(3))
    }

    private fun addMetricRow(label: String, value: String, tooltipTitle: String, tooltipBody: String) {
        val row = JPanel(BorderLayout(6, 0))
        row.background = Color.WHITE
        row.alignmentX = LEFT_ALIGNMENT
        row.border = EmptyBorder(3, 4, 3, 4)

        val nameLbl = JLabel(label)
        nameLbl.font = Font("Segoe UI", Font.PLAIN, 12)
        nameLbl.foreground = Color(55, 55, 55)

        val valLbl = JLabel(value)
        valLbl.font = Font("Segoe UI", Font.BOLD, 12)
        valLbl.foreground = Color(20, 20, 20)

        row.add(nameLbl, BorderLayout.WEST)
        row.add(valLbl, BorderLayout.EAST)
        row.maximumSize = Dimension(Int.MAX_VALUE, 24)

        val tip = wrapTooltip(tooltipTitle, tooltipBody)
        val hoverBg = Color(242, 242, 242)
        val handCursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        val hoverAdapter = object : MouseAdapter() {
            override fun mouseEntered(e: MouseEvent) {
                row.background = hoverBg
            }

            override fun mouseExited(e: MouseEvent) {
                val pt = SwingUtilities.convertPoint(e.component, e.point, row)
                if (!row.contains(pt)) {
                    row.background = Color.WHITE
                }
            }
        }

        for (comp in listOf<JComponent>(row, nameLbl, valLbl)) {
            comp.toolTipText = tip
            comp.cursor = handCursor
            comp.addMouseListener(hoverAdapter)
        }

        resultsPanel.add(row)
    }

    private fun addBottleneckRow(text: String) {
        val textLbl = JLabel("• $text")
        textLbl.font = Font("Segoe UI", Font.PLAIN, 11)
        textLbl.foreground = Color(45, 45, 45)
        textLbl.border = EmptyBorder(2, 6, 2, 4)
        textLbl.alignmentX = LEFT_ALIGNMENT
        resultsPanel.add(textLbl)
    }

    private fun updateResultsPanel(result: AnalysisResult) {
        if (graph.nodes.size < 2) {
            showEmptyResults("Добавьте минимум 2 узла и соедините их линиями связи.")
            return
        }

        val srcName = graph.getNode(sourceNodeId)?.name ?: graph.nodes.first().name
        val dstName = graph.getNode(targetNodeId)?.name ?: graph.nodes.last().name
        val deg3Count = graph.nodes.count { graph.degree(it.id) == 3 }
        val activePct = activeSlider.value
        val effPct = efficiencySlider.value

        resultsPanel.removeAll()

        addSectionHeader("ТОПОЛОГИЯ", topGap = 0)
        val statsLbl = JLabel("Узлов: ${graph.nodes.size}  |  Линий: ${graph.edges.size}  |  Степень 3: $deg3Count из ${graph.nodes.size}")
        statsLbl.font = Font("Segoe UI", Font.PLAIN, 11)
        statsLbl.foreground = Color(70, 70, 70)
        statsLbl.border = EmptyBorder(2, 4, 2, 4)
        statsLbl.alignmentX = LEFT_ALIGNMENT
        resultsPanel.add(statsLbl)

        if (result.reachablePairs < result.totalPairs) {
            val warnLbl = JLabel("Внимание: граф несвязный (${result.reachablePairs} из ${result.totalPairs} пар).")
            warnLbl.font = Font("Segoe UI", Font.BOLD, 11)
            warnLbl.foreground = Color(60, 60, 60)
            warnLbl.border = EmptyBorder(2, 4, 2, 4)
            warnLbl.alignmentX = LEFT_ALIGNMENT
            resultsPanel.add(warnLbl)
        }

        addSectionHeader("1. ОПТИМИСТИЧНАЯ ОЦЕНКА", "сеть свободна")
        addMetricRow(
            "Поток $srcName → $dstName",
            "${fmt(result.optimisticPairFlow)} Мбит/с",
            "Оптимистичный поток ($srcName → $dstName)",
            "Максимальная скорость передачи от источника $srcName к приёмнику $dstName при пустой сети. Алгоритм задействует сразу все доступные пути (прямой и обходные) без фоновой нагрузки."
        )
        addMetricRow(
            "Средний макс. поток по парам",
            "${fmt(result.optimisticAvgPairFlow)} Мбит/с",
            "Средний максимальный поток по парам",
            "Средняя максимальная скорость между двумя случайными узлами сети, если каждый раз проверять только одну пару без остального трафика."
        )
        addMetricRow(
            "Потолок узла $srcName",
            "${fmt(result.optimisticSingleNodeMax)} Мбит/с",
            "Потолок узла $srcName",
            "Локальный физический предел узла $srcName: минимум между его собственной пропускной способностью и суммой подключённых к нему линий связи."
        )

        addSectionHeader("2. РЕАЛЬНАЯ ОЦЕНКА", "активно $activePct%, КПД $effPct%")
        addMetricRow(
            "На одно соединение",
            "${fmt(result.realisticFlowPerPair)} Мбит/с",
            "Реальная скорость на одно соединение",
            "Ожидаемая полезная скорость одного диалога при $activePct% одновременно активных пар с учётом потерь на служебные заголовки протоколов (КПД $effPct%)."
        )
        addMetricRow(
            "На активный узел",
            "${fmt(result.realisticPerNode)} Мбит/с",
            "Реальная скорость на активный узел",
            "Суммарный полезный трафик одного узла по всем его одновременно активным соединениям в штатном режиме работы."
        )
        addMetricRow(
            "Суммарная по сети",
            "${fmt(result.realisticTotalNetwork)} Мбит/с",
            "Суммарная реальная пропускная способность",
            "Общий объём полезных пользовательских данных, передаваемых по всей сети одновременно при текущей доле активных связей и КПД."
        )

        addSectionHeader("3. ПЕССИМИСТИЧНАЯ ОЦЕНКА", "загрузка 100%")
        addMetricRow(
            "На одно соединение",
            "${fmt(result.pessimisticFlowPerPair)} Мбит/с",
            "Пессимистичная скорость на соединение",
            "Гарантированный минимум на одну пару при 100% нагрузке («каждый с каждым»), когда трафик идёт по кратчайшим путям и делит общие каналы и узлы поровну."
        )
        addMetricRow(
            "На активный узел",
            "${fmt(result.pessimisticPerNode)} Мбит/с",
            "Пессимистичная скорость на активный узел",
            "Минимальная суммарная скорость обмена данными для одного узла, если он одновременно держит связь со всеми остальными узлами сети."
        )
        addMetricRow(
            "Суммарная по сети",
            "${fmt(result.pessimisticTotalNetwork)} Мбит/с",
            "Суммарная пессимистичная пропускная способность",
            "Общий физический трафик всей сети при полной одновременной загрузке всех пар узлов, ограниченный самым узким местом."
        )

        addSectionHeader(
            title = "УЗКИЕ МЕСТА",
            tooltipTitle = "Узкие места сети",
            tooltipBody = "Элементы с самым низким отношением пропускной способности C к числу проходящих через них кратчайших маршрутов. Именно они первыми перегружаются и задают потолок скорости для всей сети."
        )
        if (result.bottleneckItems.isEmpty()) {
            addBottleneckRow("нет")
        } else {
            for (item in result.bottleneckItems) {
                addBottleneckRow(item)
            }
        }

        resultsPanel.add(Box.createVerticalGlue())
        resultsPanel.revalidate()
        resultsPanel.repaint()
    }

    private fun clearSelection() {
        selectedNodeId = null
        selectedEdgeId = null
        pendingEdgeStartId = null
        updateEditorPanel()
    }

    private fun syncSourceTarget() {
        if (graph.nodes.size >= 2) {
            if (graph.getNode(sourceNodeId) == null) sourceNodeId = graph.nodes.first().id
            if (graph.getNode(targetNodeId) == null || targetNodeId == sourceNodeId) {
                val midIdx = (graph.nodes.size / 2).coerceAtMost(graph.nodes.lastIndex)
                targetNodeId = graph.nodes[midIdx].id
                if (targetNodeId == sourceNodeId) targetNodeId = graph.nodes.last().id
            }
        }
        updatePairLabel()
    }

    private fun updatePairLabel() {
        val sName = graph.getNode(sourceNodeId)?.name ?: "—"
        val tName = graph.getNode(targetNodeId)?.name ?: "—"
        pairLabel.text = "Оптимистичная пара: $sName (S) → $tName (T)"
    }

    private fun updateEditorPanel() {
        val node = selectedNodeId?.let { graph.getNode(it) }
        val edge = selectedEdgeId?.let { graph.getEdge(it) }

        when {
            node != null -> {
                selectedInfoLabel.text = "Выбран узел ${node.name} (степень: ${graph.degree(node.id)})"
                nameField.isEnabled = true
                nameField.text = node.name
                capacityField.isEnabled = true
                capacityField.text = String.format(Locale.US, "%.1f", node.capacity)
                setSourceBtn.isEnabled = true
                setTargetBtn.isEnabled = true
            }
            edge != null -> {
                val u = graph.getNode(edge.fromId)?.name ?: "${edge.fromId}"
                val v = graph.getNode(edge.toId)?.name ?: "${edge.toId}"
                selectedInfoLabel.text = "Выбрана линия $u — $v"
                nameField.isEnabled = false
                nameField.text = "$u — $v"
                capacityField.isEnabled = true
                capacityField.text = String.format(Locale.US, "%.1f", edge.capacity)
                setSourceBtn.isEnabled = false
                setTargetBtn.isEnabled = false
            }
            else -> {
                selectedInfoLabel.text = "Кликните по узлу или линии на графе"
                nameField.isEnabled = false
                nameField.text = ""
                capacityField.isEnabled = false
                capacityField.text = ""
                setSourceBtn.isEnabled = false
                setTargetBtn.isEnabled = false
            }
        }
    }

    private fun applySelectedChanges() {
        val capVal = capacityField.text.replace(',', '.').toDoubleOrNull()
        if (capVal == null || capVal <= 0.0) {
            JOptionPane.showMessageDialog(this, "Введите положительное число для пропускной способности.")
            return
        }

        selectedNodeId?.let { id ->
            graph.getNode(id)?.let { node ->
                val newName = nameField.text.trim()
                if (newName.isNotEmpty()) node.name = newName
                node.capacity = capVal
            }
        }
        selectedEdgeId?.let { id ->
            graph.getEdge(id)?.let { edge ->
                edge.capacity = capVal
            }
        }
        updatePairLabel()
        updateEditorPanel()
        recalculate()
    }

    private fun recalculate() {
        syncSourceTarget()
        val result = NetworkAnalyzer.analyze(
            graph = graph,
            sourceId = sourceNodeId,
            targetId = targetNodeId,
            activeRatio = activeSlider.value / 100.0,
            efficiency = efficiencySlider.value / 100.0
        )
        lastResult = result
        updateResultsPanel(result)
        graphPanel.repaint()
    }

    private fun saveTopology() {
        val chooser = JFileChooser()
        chooser.fileFilter = FileNameExtensionFilter("JSON файлы (*.json)", "json")
        chooser.selectedFile = File("topology.json")
        if (chooser.showSaveDialog(this) == JFileChooser.APPROVE_OPTION) {
            var file = chooser.selectedFile
            if (!file.name.lowercase().endsWith(".json")) {
                file = File(file.absolutePath + ".json")
            }
            file.writeText(graph.toJson(), Charsets.UTF_8)
            JOptionPane.showMessageDialog(this, "Топология сохранена в:\n${file.absolutePath}")
        }
    }

    private fun loadTopology() {
        val chooser = JFileChooser()
        chooser.fileFilter = FileNameExtensionFilter("JSON файлы (*.json)", "json")
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            try {
                val content = chooser.selectedFile.readText(Charsets.UTF_8)
                graph.loadFromJson(content)
                clearSelection()
                graphPanel.fitGraphToView()
                syncSourceTarget()
                recalculate()
            } catch (ex: Exception) {
                JOptionPane.showMessageDialog(
                    this,
                    "Ошибка загрузки JSON: ${ex.message}",
                    "Ошибка",
                    JOptionPane.ERROR_MESSAGE
                )
            }
        }
    }

    inner class GraphCanvas : JPanel() {
        private val nodeRadius = 24
        private var draggingNodeId: Int? = null
        private var isPanning = false
        private var lastMouseX = 0
        private var lastMouseY = 0
        private var zoom = 1.0
        private var panX = 0.0
        private var panY = 0.0

        init {
            background = Color(250, 251, 253)
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)

            val mouseHandler = object : MouseAdapter() {
                override fun mousePressed(e: MouseEvent) {
                    val wx = screenToWorldX(e.x)
                    val wy = screenToWorldY(e.y)
                    val hitNode = findNodeAt(wx, wy)
                    val hitEdge = if (hitNode == null) findEdgeAt(wx, wy) else null

                    when (editMode) {
                        EditMode.SELECT_DRAG -> {
                            selectedNodeId = hitNode?.id
                            selectedEdgeId = hitEdge?.id
                            if (hitNode != null) {
                                draggingNodeId = hitNode.id
                                isPanning = false
                            } else {
                                draggingNodeId = null
                                isPanning = true
                                lastMouseX = e.x
                                lastMouseY = e.y
                            }
                            updateEditorPanel()
                            repaint()
                        }
                        EditMode.ADD_NODE -> {
                            if (hitNode == null) {
                                val created = graph.addNode(wx, wy, 500.0)
                                selectedNodeId = created.id
                                selectedEdgeId = null
                                updateEditorPanel()
                                recalculate()
                            }
                        }
                        EditMode.ADD_EDGE -> {
                            if (hitNode != null) {
                                if (pendingEdgeStartId == null) {
                                    pendingEdgeStartId = hitNode.id
                                } else {
                                    if (pendingEdgeStartId != hitNode.id) {
                                        val edge = graph.addEdge(pendingEdgeStartId!!, hitNode.id, 200.0)
                                        selectedNodeId = null
                                        selectedEdgeId = edge?.id
                                        updateEditorPanel()
                                        recalculate()
                                    }
                                    pendingEdgeStartId = null
                                }
                                repaint()
                            } else {
                                pendingEdgeStartId = null
                                repaint()
                            }
                        }
                        EditMode.DELETE -> {
                            if (hitNode != null) {
                                graph.removeNode(hitNode.id)
                                clearSelection()
                                recalculate()
                            } else if (hitEdge != null) {
                                graph.removeEdge(hitEdge.id)
                                clearSelection()
                                recalculate()
                            }
                        }
                    }
                }

                override fun mouseDragged(e: MouseEvent) {
                    if (editMode != EditMode.SELECT_DRAG) return
                    val id = draggingNodeId
                    if (id != null) {
                        graph.getNode(id)?.let { node ->
                            node.x = screenToWorldX(e.x)
                            node.y = screenToWorldY(e.y)
                            repaint()
                        }
                    } else if (isPanning) {
                        panX += e.x - lastMouseX
                        panY += e.y - lastMouseY
                        lastMouseX = e.x
                        lastMouseY = e.y
                        repaint()
                    }
                }

                override fun mouseReleased(e: MouseEvent) {
                    draggingNodeId = null
                    isPanning = false
                }
            }

            addMouseListener(mouseHandler)
            addMouseMotionListener(mouseHandler)
            addMouseWheelListener { e ->
                val oldZoom = zoom
                val factor = if (e.wheelRotation < 0) 1.15 else 1.0 / 1.15
                val newZoom = (oldZoom * factor).coerceIn(0.1, 5.0)
                val wx = (e.x - panX) / oldZoom
                val wy = (e.y - panY) / oldZoom
                zoom = newZoom
                panX = e.x - wx * zoom
                panY = e.y - wy * zoom
                repaint()
            }
        }

        fun resetView() {
            zoom = 1.0
            panX = 0.0
            panY = 0.0
        }

        fun fitGraphToView() {
            if (graph.nodes.isEmpty()) {
                resetView()
                return
            }
            val minX = graph.nodes.minOf { it.x } - 60.0
            val maxX = graph.nodes.maxOf { it.x } + 60.0
            val minY = graph.nodes.minOf { it.y } - 60.0
            val maxY = graph.nodes.maxOf { it.y } + 60.0
            val graphW = (maxX - minX).coerceAtLeast(1.0)
            val graphH = (maxY - minY).coerceAtLeast(1.0)
            val viewW = width.takeIf { it > 100 }?.toDouble() ?: 740.0
            val viewH = height.takeIf { it > 100 }?.toDouble() ?: 600.0
            zoom = minOf(viewW / graphW, viewH / graphH, 1.0).coerceIn(0.1, 5.0)
            val cx = (minX + maxX) / 2.0
            val cy = (minY + maxY) / 2.0
            panX = viewW / 2.0 - cx * zoom
            panY = viewH / 2.0 - cy * zoom
        }

        private fun screenToWorldX(sx: Int): Double = (sx - panX) / zoom

        private fun screenToWorldY(sy: Int): Double = (sy - panY) / zoom

        private fun findNodeAt(wx: Double, wy: Double): NetNode? =
            graph.nodes.lastOrNull { hypot(it.x - wx, it.y - wy) <= nodeRadius + 4.0 / zoom }

        private fun findEdgeAt(wx: Double, wy: Double): NetEdge? =
            graph.edges.firstOrNull { edge ->
                val u = graph.getNode(edge.fromId) ?: return@firstOrNull false
                val v = graph.getNode(edge.toId) ?: return@firstOrNull false
                Line2D.ptSegDist(u.x, u.y, v.x, v.y, wx, wy) <= 8.0 / zoom
            }

        override fun paintComponent(g: Graphics) {
            super.paintComponent(g)
            val g2 = g as Graphics2D
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)

            g2.color = Color(238, 241, 246)
            var gridStep = 35.0 * zoom
            while (gridStep < 20.0) gridStep *= 2.0
            while (gridStep > 80.0) gridStep /= 2.0
            val startX = ((panX % gridStep) + gridStep) % gridStep
            val startY = ((panY % gridStep) + gridStep) % gridStep
            var gx = startX
            while (gx < width) {
                g2.drawLine(gx.toInt(), 0, gx.toInt(), height)
                gx += gridStep
            }
            var gy = startY
            while (gy < height) {
                g2.drawLine(0, gy.toInt(), width, gy.toInt())
                gy += gridStep
            }

            val oldTransform = g2.transform
            g2.translate(panX, panY)
            g2.scale(zoom, zoom)

            val res = lastResult
            val selectionColor = Color(145, 45, 200)

            for (edge in graph.edges) {
                val u = graph.getNode(edge.fromId) ?: continue
                val v = graph.getNode(edge.toId) ?: continue

                val isSelected = edge.id == selectedEdgeId
                val color: Color
                val strokeWidth: Float
                val labelText: String

                if (visualMode == VisualMode.OPTIMISTIC_FLOW && res != null) {
                    val flow = res.optimisticEdgeFlows[edge.id] ?: 0.0
                    color = when {
                        isSelected -> selectionColor
                        flow > 0.01 && flow >= edge.capacity - 0.01 -> Color(210, 45, 45)
                        flow > 0.01 -> Color(30, 115, 220)
                        else -> Color(185, 195, 205)
                    }
                    strokeWidth = if (flow > 0.01 || isSelected) 3.5f else 2.0f
                    labelText = if (flow > 0.01) "${flow.toInt()}/${edge.capacity.toInt()}" else "${edge.capacity.toInt()}"
                } else {
                    val util = res?.edgeUtilizations?.get(edge.id) ?: 0.0
                    val isBottleneck = res?.bottleneckEdgeIds?.contains(edge.id) == true
                    color = when {
                        isSelected -> selectionColor
                        isBottleneck -> Color(220, 40, 40)
                        util >= 0.75 -> Color(230, 125, 30)
                        else -> Color(95, 130, 165)
                    }
                    strokeWidth = if (isBottleneck || isSelected) 4.0f else 2.4f
                    labelText = "${edge.capacity.toInt()}"
                }

                g2.color = color
                g2.stroke = BasicStroke(strokeWidth)
                g2.drawLine(u.x.toInt(), u.y.toInt(), v.x.toInt(), v.y.toInt())

                val mx = ((u.x + v.x) / 2.0).toInt()
                val my = ((u.y + v.y) / 2.0).toInt()
                g2.font = Font("Segoe UI", Font.BOLD, 11)
                val fm = g2.fontMetrics
                val tw = fm.stringWidth(labelText)
                g2.color = Color(255, 255, 255, 230)
                g2.fillRoundRect(mx - tw / 2 - 4, my - 9, tw + 8, 17, 6, 6)
                g2.color = color.darker()
                g2.drawString(labelText, mx - tw / 2, my + 4)
            }

            for (node in graph.nodes) {
                val x = node.x.toInt()
                val y = node.y.toInt()
                val isSelected = node.id == selectedNodeId
                val isPending = node.id == pendingEdgeStartId
                val isSource = node.id == sourceNodeId
                val isTarget = node.id == targetNodeId
                val isBottleneck = visualMode == VisualMode.BOTTLENECKS &&
                        res?.bottleneckNodeIds?.contains(node.id) == true

                val fillColor = when {
                    isBottleneck -> Color(255, 210, 210)
                    isSource -> Color(215, 245, 220)
                    isTarget -> Color(215, 232, 255)
                    else -> Color.WHITE
                }
                val borderColor = when {
                    isSelected || isPending -> selectionColor
                    isBottleneck -> Color(210, 35, 35)
                    isSource -> Color(30, 150, 65)
                    isTarget -> Color(30, 100, 210)
                    else -> Color(60, 85, 115)
                }

                g2.color = fillColor
                g2.fillOval(x - nodeRadius, y - nodeRadius, nodeRadius * 2, nodeRadius * 2)
                g2.color = borderColor
                g2.stroke = BasicStroke(if (isSelected || isPending || isBottleneck) 3.2f else 2.2f)
                g2.drawOval(x - nodeRadius, y - nodeRadius, nodeRadius * 2, nodeRadius * 2)

                val tag = when {
                    isSource -> "${node.name}(S)"
                    isTarget -> "${node.name}(T)"
                    else -> node.name
                }
                g2.font = Font("Segoe UI", Font.BOLD, 12)
                val fm1 = g2.fontMetrics
                g2.color = Color(25, 35, 50)
                g2.drawString(tag, x - fm1.stringWidth(tag) / 2, y + 2)

                val capStr = "C:${node.capacity.toInt()}"
                g2.font = Font("Segoe UI", Font.PLAIN, 10)
                val fm2 = g2.fontMetrics
                g2.color = Color(80, 95, 115)
                g2.drawString(capStr, x - fm2.stringWidth(capStr) / 2, y + 14)

                val degStr = "deg=${graph.degree(node.id)}"
                g2.color = Color(110, 120, 135)
                g2.drawString(degStr, x - fm2.stringWidth(degStr) / 2, y - nodeRadius - 4)
            }

            g2.transform = oldTransform

            g2.font = Font("Segoe UI", Font.PLAIN, 11)
            g2.color = Color(90, 100, 115)
            val hint = when (editMode) {
                EditMode.SELECT_DRAG -> "ЛКМ: выбрать узел/линию или перетащить узел"
                EditMode.ADD_NODE -> "ЛКМ по пустому месту: добавить новый узел"
                EditMode.ADD_EDGE -> "ЛКМ по 1-му, затем по 2-му узлу: провести линию"
                EditMode.DELETE -> "ЛКМ по узлу или линии: удалить элемент"
            }
            g2.drawString("Подсказка: $hint ", 12, height - 10)
        }
    }
}

fun main() {
    try {
        UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName())
    } catch (_: Exception) {
    }
    SwingUtilities.invokeLater {
        TelecomMainWindow().isVisible = true
    }
}
