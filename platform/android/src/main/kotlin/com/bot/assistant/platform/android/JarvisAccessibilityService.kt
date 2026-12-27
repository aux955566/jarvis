package com.bot.assistant.platform.android

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.bot.assistant.core.domain.agent.DeviceController
import com.bot.assistant.core.domain.agent.GlobalKey
import com.bot.assistant.core.domain.agent.ScreenElement
import com.bot.assistant.core.domain.agent.ScreenSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Gives the SCREEN sub-agent eyes and hands. The user turns it on manually in
 * Android Settings. It does nothing on its own: it only acts when an agent run calls it.
 */
class JarvisAccessibilityService : AccessibilityService(), DeviceController {

    private var nodes: Map<Int, AccessibilityNodeInfo> = emptyMap()
    private var stopOverlay: View? = null
    private var confirmOverlay: View? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onDestroy() {
        hideStopButton()
        remove(confirmOverlay)
        instance = null
        super.onDestroy()
    }

    override fun isLocked(): Boolean =
        (getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked

    override suspend fun snapshot(): ScreenSnapshot? = withContext(Dispatchers.Main) {
        val root = rootInActiveWindow ?: return@withContext null
        val map = LinkedHashMap<Int, AccessibilityNodeInfo>()
        val elements = mutableListOf<ScreenElement>()

        fun walk(node: AccessibilityNodeInfo, depth: Int) {
            if (elements.size >= 60 || depth > 40) return
            if (node.isVisibleToUser) {
                val interactive = node.isClickable || node.isEditable || node.isScrollable
                val own = ownText(node)
                if (interactive || own.isNotBlank()) {
                    val id = elements.size + 1
                    val label = if (interactive && !node.isScrollable) describe(node) else own
                    elements += ScreenElement(
                        id = id,
                        label = label,
                        clickable = node.isClickable,
                        editable = node.isEditable,
                        scrollable = node.isScrollable,
                        password = node.isPassword
                    )
                    map[id] = node
                }
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let { walk(it, depth + 1) }
        }
        walk(root, 0)
        nodes = map
        ScreenSnapshot(root.packageName?.toString().orEmpty(), elements)
    }

    private fun ownText(node: AccessibilityNodeInfo): String =
        if (node.isPassword) "password"
        else (node.text ?: node.contentDescription ?: node.hintText)?.toString()?.trim().orEmpty()

    /** Rows and icon buttons often have no text of their own: use child text, then the view id. */
    private fun describe(node: AccessibilityNodeInfo): String {
        val parts = mutableListOf<String>()
        fun collect(n: AccessibilityNodeInfo, depth: Int) {
            if (parts.size >= 4 || depth > 4) return
            ownText(n).takeIf { it.isNotBlank() }?.let { parts += it }
            for (i in 0 until n.childCount) n.getChild(i)?.let { collect(it, depth + 1) }
        }
        collect(node, 0)
        val text = parts.joinToString(" ")
        val idName = node.viewIdResourceName?.substringAfter(":id/").orEmpty()
        return text.ifBlank { idName }
    }

    /** Re-reads the node so we never act on something that changed since the snapshot. */
    private fun fresh(element: ScreenElement): AccessibilityNodeInfo? {
        val node = nodes[element.id] ?: return null
        if (!node.refresh() || !node.isVisibleToUser) return null
        val now = if (element.scrollable) ownText(node) else describe(node)
        return if (element.editable || now == element.label) node else null
    }

    override suspend fun tap(element: ScreenElement): Boolean = withContext(Dispatchers.Main) {
        var node = fresh(element) ?: return@withContext false
        while (!node.isClickable) node = node.parent ?: return@withContext false
        node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    override suspend fun type(element: ScreenElement, text: String): Boolean = withContext(Dispatchers.Main) {
        val node = fresh(element) ?: return@withContext false
        if (node.isPassword) return@withContext false
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    override suspend fun enter(element: ScreenElement): Boolean = withContext(Dispatchers.Main) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return@withContext false
        val node = fresh(element) ?: return@withContext false
        node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
    }

    override suspend fun scroll(down: Boolean): Boolean = withContext(Dispatchers.Main) {
        val action = if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        nodes.values.filter { it.isScrollable && it.refresh() }
            .maxByOrNull { n -> Rect().also { n.getBoundsInScreen(it) }.let { it.width().toLong() * it.height() } }
            ?.performAction(action) ?: false
    }

    override suspend fun press(key: GlobalKey): Boolean = withContext(Dispatchers.Main) {
        performGlobalAction(
            when (key) {
                GlobalKey.BACK -> GLOBAL_ACTION_BACK
                GlobalKey.HOME -> GLOBAL_ACTION_HOME
                GlobalKey.RECENTS -> GLOBAL_ACTION_RECENTS
                GlobalKey.NOTIFICATIONS -> GLOBAL_ACTION_NOTIFICATIONS
            }
        )
    }

    override fun resolvePackage(name: String): String? {
        val wanted = name.trim().lowercase()
        if (wanted.isEmpty()) return null
        val apps = packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
        ).map { it.loadLabel(packageManager).toString().lowercase() to it.activityInfo.packageName }
        return (apps.firstOrNull { it.first == wanted }
            ?: apps.firstOrNull { it.first.startsWith(wanted) }
            ?: apps.firstOrNull { wanted.length >= 3 && it.first.contains(wanted) })?.second
    }

    override suspend fun openApp(name: String): Boolean = withContext(Dispatchers.Main) {
        val pkg = resolvePackage(name) ?: return@withContext false
        val intent = packageManager.getLaunchIntentForPackage(pkg) ?: return@withContext false
        runCatching { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
            .also { delay(600) }
    }

    override suspend fun confirm(message: String): Boolean = withContext(Dispatchers.Main) {
        withTimeoutOrNull(30_000L) {
            suspendCancellableCoroutine<Boolean> { cont ->
                val box = panel()
                box.addView(text(message))
                val row = LinearLayout(this@JarvisAccessibilityService)
                fun answer(value: Boolean) {
                    remove(confirmOverlay)
                    confirmOverlay = null
                    if (cont.isActive) cont.resume(value)
                }
                row.addView(button("Deny") { answer(false) })
                row.addView(button("Allow") { answer(true) })
                box.addView(row)
                confirmOverlay = box
                add(box, Gravity.CENTER)
                cont.invokeOnCancellation { box.post { remove(box) } }
            }
        } ?: false.also {
            remove(confirmOverlay)
            confirmOverlay = null
        }
    }

    fun showStopButton(onStop: () -> Unit) {
        hideStopButton()
        val box = panel()
        box.addView(button("■ STOP JARVIS") { onStop() })
        stopOverlay = box
        add(box, Gravity.TOP or Gravity.END)
    }

    fun hideStopButton() {
        val action = {
            remove(stopOverlay)
            stopOverlay = null
        }
        if (Looper.myLooper() == Looper.getMainLooper()) action()
        else Handler(Looper.getMainLooper()).post(action)
    }

    private fun panel() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(Color.parseColor("#F0101820"))
        setPadding(24, 16, 24, 16)
    }

    private fun text(value: String) = TextView(this).apply {
        text = value
        setTextColor(Color.WHITE)
        textSize = 16f
        setPadding(0, 0, 0, 16)
    }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        // Refuse taps while another app draws over this button (tapjacking).
        filterTouchesWhenObscured = true
        setOnClickListener { onClick() }
    }

    private fun add(view: View, gravity: Int) {
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply { this.gravity = gravity }
        runCatching { (getSystemService(Context.WINDOW_SERVICE) as WindowManager).addView(view, params) }
    }

    private fun remove(view: View?) {
        if (view == null) return
        runCatching { (getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(view) }
    }

    companion object {
        @Volatile
        var instance: JarvisAccessibilityService? = null
            private set

        fun settingsIntent(): Intent =
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
