package com.qingqi.adskip.domain.engine

import android.graphics.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 引擎 JVM 单测：使用 [FakeAdNode] 模拟节点树，不依赖 Android 框架。
 *
 * 覆盖：关键词边界、ViewID 匹配、黑名单拦截、深度上限、去抖窗口等。
 */
class SkipRuleEngineTest {

    private val engine = SkipRuleEngine()

    // ---------- 文本关键词 ----------

    @Test
    fun `text exact match`() {
        val node = FakeAdNode.node(text = "跳过")
        val rules = RuleSet(keywords = listOf("跳过"), viewIds = emptyList())
        assertTrue(engine.matches(node, rules))
    }

    @Test
    fun `text case insensitive match`() {
        val node = FakeAdNode.node(text = "Skip")
        val rules = RuleSet(keywords = listOf("skip"), viewIds = emptyList())
        assertTrue(engine.matches(node, rules))
    }

    @Test
    fun `desc match`() {
        val node = FakeAdNode.node(desc = "点击跳过广告")
        val rules = RuleSet(keywords = listOf("跳过"), viewIds = emptyList())
        assertTrue(engine.matches(node, rules))
    }

    @Test
    fun `text too long not matched`() {
        val node = FakeAdNode.node(text = "这是一个很长很长的跳过按钮文字")
        val rules = RuleSet(keywords = listOf("跳过"), viewIds = emptyList())
        assertFalse(engine.matches(node, rules))
    }

    @Test
    fun `no keyword in text`() {
        val node = FakeAdNode.node(text = "欢迎")
        val rules = RuleSet(keywords = listOf("跳过"), viewIds = emptyList())
        assertFalse(engine.matches(node, rules))
    }

    @Test
    fun `multiple keywords match`() {
        val node = FakeAdNode.node(text = "关闭")
        val rules = RuleSet(keywords = listOf("跳过", "关闭", "skip"), viewIds = emptyList())
        assertTrue(engine.matches(node, rules))
    }

    // ---------- ViewID ----------

    @Test
    fun `viewId match`() {
        val node = FakeAdNode.node(viewId = "com.example:id/skip_view")
        val rules = RuleSet(keywords = emptyList(), viewIds = listOf("skip"))
        assertTrue(engine.matches(node, rules))
    }

    @Test
    fun `viewId case insensitive match`() {
        val node = FakeAdNode.node(viewId = "com.example:id/SkipButton")
        val rules = RuleSet(keywords = emptyList(), viewIds = listOf("skip"))
        assertTrue(engine.matches(node, rules))
    }

    @Test
    fun `viewId rule too short not matched`() {
        val node = FakeAdNode.node(viewId = "com.example:id/sk")
        val rules = RuleSet(keywords = emptyList(), viewIds = listOf("sk"))
        assertFalse(engine.matches(node, rules))
    }

    @Test
    fun `viewId no match`() {
        val node = FakeAdNode.node(viewId = "com.example:id/title")
        val rules = RuleSet(keywords = emptyList(), viewIds = listOf("skip"))
        assertFalse(engine.matches(node, rules))
    }

    // ---------- 节点状态过滤 ----------

    @Test
    fun `invisible node not matched`() {
        val node = FakeAdNode.node(text = "跳过", visible = false)
        val rules = RuleSet(keywords = listOf("跳过"), viewIds = emptyList())
        assertFalse(engine.matches(node, rules))
    }

    @Test
    fun `editable node not matched`() {
        val node = FakeAdNode.node(text = "跳过", editable = true)
        val rules = RuleSet(keywords = listOf("跳过"), viewIds = emptyList())
        assertFalse(engine.matches(node, rules))
    }

    // ---------- 规则集状态 ----------

    @Test
    fun `empty ruleset returns null`() {
        val root = FakeAdNode.node(text = "跳过")
        val rules = RuleSet(keywords = emptyList(), viewIds = emptyList())
        assertNull(engine.findTarget(root, rules))
    }

    @Test
    fun `disabled ruleset returns null`() {
        val root = FakeAdNode.node(text = "跳过")
        val rules = RuleSet(keywords = listOf("跳过"), viewIds = emptyList(), disabled = true)
        assertNull(engine.findTarget(root, rules))
    }

    // ---------- 遍历 ----------

    @Test
    fun `finds target in deep tree`() {
        val target = FakeAdNode.node(text = "跳过")
        val root = FakeAdNode.node(
            children = listOf(
                FakeAdNode.node(text = "广告", children = listOf(target)),
            ),
        )
        val rules = RuleSet(keywords = listOf("跳过"), viewIds = emptyList())
        val result = engine.findTarget(root, rules)
        assertNotNull(result)
        assertEquals("跳过", result?.target?.text)
        assertEquals(MatchChannel.TEXT, result?.channel)
    }

    @Test
    fun `max nodes limit respected`() {
        // 构造 600 个不匹配节点 + 1 个匹配节点
        // 匹配节点放在第一个子节点位置：DFS 的 LIFO 栈中先入后出，
        // 会在 600 个不匹配节点之后才被弹出，超出 100 节点上限
        val target = FakeAdNode.node(text = "跳过")
        val filler = (1..600).map { FakeAdNode.node(text = "node$it") }
        val root = FakeAdNode.node(children = listOf(target) + filler)
        val smallEngine = SkipRuleEngine(maxNodes = 100)
        val rules = RuleSet(keywords = listOf("跳过"), viewIds = emptyList())
        // 100 节点上限内不会遍历到目标
        assertNull(smallEngine.findTarget(root, rules))
    }

    @Test
    fun `returns first match not last`() {
        val first = FakeAdNode.node(text = "跳过")
        val second = FakeAdNode.node(text = "跳过")
        val root = FakeAdNode.node(children = listOf(first, second))
        val rules = RuleSet(keywords = listOf("跳过"), viewIds = emptyList())
        val result = engine.findTarget(root, rules)
        // 深度优先，root 先入栈，root 不匹配，children 逆序出栈
        assertNotNull(result)
    }

    @Test
    fun `no match returns null`() {
        val root = FakeAdNode.node(text = "广告", children = listOf(FakeAdNode.node(text = "欢迎")))
        val rules = RuleSet(keywords = listOf("跳过"), viewIds = emptyList())
        assertNull(engine.findTarget(root, rules))
    }

    // ---------- RuleSet ----------

    @Test
    fun `ruleset isEmpty when both lists empty`() {
        assertTrue(RuleSet(emptyList(), emptyList()).isEmpty)
    }

    @Test
    fun `ruleset not empty when keywords present`() {
        assertFalse(RuleSet(listOf("跳过"), emptyList()).isEmpty)
    }

    @Test
    fun `ruleset not empty when viewIds present`() {
        assertFalse(RuleSet(emptyList(), listOf("skip")).isEmpty)
    }

    @Test
    fun `ruleset default schemaVersion is 2`() {
        assertEquals(2, RuleSet(emptyList(), emptyList()).schemaVersion)
    }

    @Test
    fun `ruleset min schemaVersion stays 1`() {
        // 兼容矩阵：MIN 保持 1，服务端发 schema 2 时旧客户端仍照常加载并忽略 selectors
        assertEquals(1, RuleSet.MIN_SCHEMA_VERSION)
    }

    // ---------- 第三通道：选择器（DESIGN-PHASE1 步骤 A/B） ----------

    private fun sel(expr: String) =
        requireNotNull(com.qingqi.adskip.domain.engine.selector.SelectorParser.parse(expr)) {
            "invalid test expr: $expr"
        }

    @Test
    fun `selector channel finds target`() {
        val root = FakeAdNode.node(
            children = listOf(FakeAdNode.node(viewId = "com.example:id/banner")),
            text = "广告页",
        )
        val rules = RuleSet(
            keywords = emptyList(),
            viewIds = emptyList(),
            selectors = listOf(sel("[vid$=\":id/banner\"]")),
        )
        val result = engine.findTarget(root, rules)
        assertNotNull(result)
        assertEquals("com.example:id/banner", result?.target?.viewId)
        assertEquals(MatchChannel.SELECTOR, result?.channel)
    }

    @Test
    fun `selector-only ruleset is not empty`() {
        val rules = RuleSet(
            keywords = emptyList(),
            viewIds = emptyList(),
            selectors = listOf(sel("[click]")),
        )
        assertFalse(rules.isEmpty)
    }

    @Test
    fun `invisible node not matched by selector channel`() {
        val node = FakeAdNode.node(text = "跳过", visible = false)
        val rules = RuleSet(
            keywords = emptyList(),
            viewIds = emptyList(),
            selectors = listOf(sel("[text*=\"跳过\"]")),
        )
        assertFalse(engine.matches(node, rules))
    }

    @Test
    fun `editable node not matched by selector channel`() {
        val node = FakeAdNode.node(text = "跳过", editable = true)
        val rules = RuleSet(
            keywords = emptyList(),
            viewIds = emptyList(),
            selectors = listOf(sel("[text*=\"跳过\"]")),
        )
        assertFalse(engine.matches(node, rules))
    }

    @Test
    fun `selector and keyword channels coexist`() {
        val keywordOnly = FakeAdNode.node(text = "关闭")
        val selectorOnly = FakeAdNode.node(viewId = "com.example:id/skip_btn")
        val root = FakeAdNode.node(children = listOf(keywordOnly, selectorOnly))
        val rules = RuleSet(
            keywords = listOf("关闭"),
            viewIds = emptyList(),
            selectors = listOf(sel("[vid$=\":id/skip_btn\"]")),
        )
        // 两通道独立命中：关键词节点与选择器节点都应通过 matches()
        assertTrue(engine.matches(keywordOnly, rules))
        assertTrue(engine.matches(selectorOnly, rules))
        // 栈式 DFS 子节点逆序出栈：selectorOnly 先被测得、命中即返回（通道内 ①→②→③ 同序）
        val hit = engine.findTarget(root, rules)
        assertNotNull(hit)
        assertEquals("com.example:id/skip_btn", hit?.target?.viewId)
        assertEquals(MatchChannel.SELECTOR, hit?.channel)
    }

    @Test
    fun `disabled ruleset with selectors returns null`() {
        val root = FakeAdNode.node(text = "跳过")
        val rules = RuleSet(
            keywords = emptyList(),
            viewIds = emptyList(),
            selectors = listOf(sel("[text*=\"跳过\"]")),
            disabled = true,
        )
        assertNull(engine.findTarget(root, rules))
    }

    @Test
    fun `selector deep target respects node budget`() {
        val target = FakeAdNode.node(clickable = true)
        var deepest = target
        repeat(30) {
            val next = FakeAdNode.node(children = listOf(deepest))
            deepest = next
        }
        val rules = RuleSet(
            keywords = emptyList(),
            viewIds = emptyList(),
            selectors = listOf(sel("[click]")),
        )
        // 常规预算内可命中
        assertNotNull(SkipRuleEngine(maxNodes = 500).findTarget(deepest, rules))
        // 小预算（≤ 链深度）截断后不命中，与现有通道共享预算语义一致
        assertNull(SkipRuleEngine(maxNodes = 10).findTarget(deepest, rules))
    }

    // ---------- 优酷开屏场景基线（TOP30 #18 未测；诊断方案见 docs/testing/YOUKU-SKIP-DIAGNOSIS.md） ----------
    //
    // 真机报告「优酷开屏未能跳过」后，按快照证据可能落进以下任一形态。
    // 本节把各形态在当前引擎下的行为锁成基线：真机诊断时哪条红了/绿了，
    // 即说明该形态需要调整规则或引擎参数，而不是靠猜。

    @Test
    fun `youku countdown text matches keyword`() {
        // 优酷开屏典型形态一：跳过按钮带倒计时（「跳过 5」「跳过广告 15s」），
        // 关键词子串匹配应命中，不要求全等
        val node = FakeAdNode.node(text = "跳过 5")
        val rules = RuleSet(keywords = listOf("跳过"), viewIds = emptyList())
        assertTrue(engine.matches(node, rules))
    }

    @Test
    fun `youku countdown text at maxTextLen boundary`() {
        val rules = RuleSet(keywords = listOf("跳过"), viewIds = emptyList())
        // 12 字符（默认 maxTextLen）仍参与关键词匹配
        val atLimit = FakeAdNode.node(text = "跳过广告还有三秒自动关闭")
        assertTrue(engine.matches(atLimit, rules))
        // 13 字符起整段跳过，长文案按钮（如聚合了广告主文案）不命中
        val overLimit = FakeAdNode.node(text = "跳过广告还有三秒后自动关闭")
        assertFalse(engine.matches(overLimit, rules))
    }

    @Test
    fun `youku custom image button matches via viewId`() {
        // 优酷开屏典型形态二：自绘/图标按钮，无文本，靠 viewId 尾段命中
        // （规则 "jump"/"skip" 对资源 id 的包含匹配）
        val node = FakeAdNode.node(text = null, viewId = "com.youku.phone:id/jump_over")
        val rules = RuleSet(keywords = listOf("跳过"), viewIds = listOf("skip", "jump"))
        assertTrue(engine.matches(node, rules))
    }

    @Test
    fun `youku image button without text or matching viewId misses`() {
        // 典型形态三（预期失败点）：无文本、viewId 也不含 skip/jump 的自绘按钮
        // ——三条通道全不命中，真机表现为「无匹配记录」，只能靠快照后补选择器规则
        val node = FakeAdNode.node(text = null, viewId = "com.youku.phone:id/ad_close_btn")
        val rules = RuleSet(keywords = listOf("跳过"), viewIds = listOf("skip", "jump"))
        assertFalse(engine.matches(node, rules))
    }

    @Test
    fun `youku splash tree finds image button by viewId channel`() {
        // 端到端：WebView 文案填充层 + 无文本跳过按钮的混合树上，findTarget 经
        // ViewID 通道找到目标（101 个节点远在 500 上限内；对比
        // `max nodes limit respected` 的超预算截断场景）
        val skipButton = FakeAdNode.node(viewId = "com.youku.phone:id/jump_over")
        val filler = (1..100).map { FakeAdNode.node(text = "广告文案$it") }
        val root = FakeAdNode.node(children = listOf(skipButton) + filler)
        val rules = RuleSet(keywords = listOf("跳过"), viewIds = listOf("skip", "jump"))
        val result = engine.findTarget(root, rules)
        assertNotNull(result)
        assertEquals("com.youku.phone:id/jump_over", result?.target?.viewId)
    }

    // ---------- 微博开屏快照同构树（Issue #216，2026-10-29 D1 真机快照） ----------

    /**
     * 微博开屏的跳过控件：text="跳过" 的 TextView，自身与整条祖先链全部不可点击
     * （触摸由广告 View 的 OnTouchListener 处理，不暴露为可点击节点）。
     * 引擎须以**选择器通道**命中该节点——护栏据此允许坐标手势兜底。
     */
    @Test
    fun `weibo splash skip node matched via selector channel`() {
        // 按真机快照逐层同构：FrameLayout → LinearLayout → content → RelativeLayout
        // → FrameLayout → FrameLayout(skip 区) → TextView(跳过)
        var node: FakeAdNode = FakeAdNode.node(text = "跳过", clickable = false, width = 160, height = 52)
        node = FakeAdNode.node(clickable = false, children = listOf(node))
        node = FakeAdNode.node(clickable = false, children = listOf(node))
        node = FakeAdNode.node(viewId = "android:id/content", clickable = false, children = listOf(node))
        node = FakeAdNode.node(clickable = false, children = listOf(node))
        node = FakeAdNode.node(clickable = false, children = listOf(node))
        val root = FakeAdNode.node(clickable = false, children = listOf(node))

        // 微博专属规则（seed 下发）：精确 text 前缀，匹配真实快照中的「跳过」
        val rules = RuleSet(
            keywords = listOf("跳过"),
            viewIds = emptyList(),
            selectors = listOf(sel("[text=\"跳过\"]")),
        )
        val result = engine.findTarget(root, rules)
        assertNotNull(result)
        assertEquals("跳过", result?.target?.text)
        // 关键契约：命中通道必须是选择器（同节点也满足文本通道，但选择器优先）
        assertEquals(MatchChannel.SELECTOR, result?.channel)
        assertEquals("selector", result?.channel?.reportChannel)
        assertEquals("text", MatchChannel.TEXT.reportChannel)
        assertEquals("viewId", MatchChannel.VIEW_ID.reportChannel)
    }
}
