package com.yc.limitreminder

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

object DouyinPages {

    const val PKG = "com.ss.android.ugc.aweme"

    private const val MAX_NODES = 4000
    private const val MAX_DEPTH = 60

    private const val VIDEO_PAGER_DESC = "视频"
    private const val PAUSE_VIDEO_DESC = "暂停视频"
    private const val COMMENT_DESC_PREFIX = "评论"
    private const val SEARCH_BAR_ID = "com.ss.android.ugc.aweme:id/et_search_kw"
    private const val SEARCH_BAR_HINT = "搜你想看的"
    // 个人主页（作者主页）顶部统计栏的精确标签；信息流页面没有这两个词（真机 dump 验证）
    private const val PROFILE_HIT_LIKE = "获赞"
    private const val PROFILE_FANS = "粉丝"
    private val panelTextHints = listOf("发条评论", "说点什么")
    private val panelCountRegex = Regex("^评论\\s*\\d+$")

    class Scan(
        val feed: Boolean,
        val commentOpen: Boolean,
        val commentRects: List<Rect>,
        val search: Boolean,
        val profile: Boolean
    )

    fun scan(root: AccessibilityNodeInfo): Scan {
        var video = false
        var commentEntry = false
        var panel = false
        val rects = mutableListOf<Rect>()
        val search = hasSearchBar(root)
        val profile = hasExactText(root, PROFILE_HIT_LIKE) || hasExactText(root, PROFILE_FANS)

        for (node in root.findAccessibilityNodeInfosByText(VIDEO_PAGER_DESC)) {
            val desc = node.contentDescription?.toString()?.trim() ?: continue
            if (desc == VIDEO_PAGER_DESC || desc.startsWith(PAUSE_VIDEO_DESC)) video = true
        }
        for (node in root.findAccessibilityNodeInfosByText(COMMENT_DESC_PREFIX)) {
            val desc = node.contentDescription?.toString()?.trim()
            val text = node.text?.toString()?.trim()
            if (desc != null && desc.startsWith(COMMENT_DESC_PREFIX)) {
                commentEntry = true
                rects.add(boundsOf(node))
            }
            if (text != null && (panelTextHints.any { text.contains(it) } || panelCountRegex.matches(text))) {
                panel = true
                rects.add(boundsOf(node))
            }
        }
        panelTextHints.filterNot { it.contains(COMMENT_DESC_PREFIX) }.forEach { hint ->
            for (node in root.findAccessibilityNodeInfosByText(hint)) {
                val text = node.text?.toString()?.trim() ?: continue
                if (text.contains(hint)) {
                    panel = true
                    rects.add(boundsOf(node))
                }
            }
        }
        return Scan(video && commentEntry, panel, rects, search, profile)
    }

    private fun hasExactText(root: AccessibilityNodeInfo, value: String): Boolean =
        root.findAccessibilityNodeInfosByText(value).any {
            it.text?.toString()?.trim() == value
        }

    // 搜索链路（结果列表、搜索视频沉浸页）里也有「暂停视频」和「评论」按钮，
    // 但顶部的搜索框 et_search_kw 是首页信息流没有的
    private fun hasSearchBar(root: AccessibilityNodeInfo): Boolean {
        val byId = runCatching {
            root.findAccessibilityNodeInfosByViewId(SEARCH_BAR_ID)
        }.getOrDefault(emptyList())
        if (byId.isNotEmpty()) return true
        return root.findAccessibilityNodeInfosByText(SEARCH_BAR_HINT).any { node ->
            node.text?.toString()?.contains(SEARCH_BAR_HINT) == true
        }
    }

    fun dumpTree(root: AccessibilityNodeInfo): String {
        val sb = StringBuilder()
        val stack = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        stack.addLast(root to 0)
        var visited = 0
        while (stack.isNotEmpty() && visited < MAX_NODES) {
            val (node, depth) = stack.removeLast()
            visited++
            sb.append("  ".repeat(depth))
                .append(node.className)
                .append(" id=").append(node.viewIdResourceName)
                .append(" text=").append(quote(node.text?.toString()))
                .append(" desc=").append(quote(node.contentDescription?.toString()))
                .append(" bounds=").append(boundsOf(node))
                .append(" clickable=").append(node.isClickable)
                .append(" scrollable=").append(node.isScrollable)
                .append('\n')
            if (depth >= MAX_DEPTH) continue
            for (i in node.childCount - 1 downTo 0) {
                val child = node.getChild(i) ?: continue
                stack.addLast(child to depth + 1)
            }
        }
        return sb.toString()
    }

    private fun quote(value: String?): String =
        if (value == null) "-" else "\"" + value.replace("\n", "\\n") + "\""

    private fun boundsOf(node: AccessibilityNodeInfo): Rect {
        val rect = Rect()
        node.getBoundsInScreen(rect)
        return rect
    }
}
