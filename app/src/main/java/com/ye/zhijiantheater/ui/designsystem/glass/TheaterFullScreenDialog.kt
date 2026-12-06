package com.ye.zhijiantheater.ui.designsystem.glass

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import androidx.activity.ComponentDialog
import androidx.activity.addCallback
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionContext
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCompositionContext
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.findViewTreeViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.findViewTreeSavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.ye.zhijiantheater.R
import com.ye.zhijiantheater.ui.theme.LocalTheaterPalette

/**
 * 纯逻辑策略：统一决定全屏 Edge-to-Edge 弹层窗口的输入法避让与刘海延伸模式。
 * - API 30+ 使用 SOFT_INPUT_ADJUST_NOTHING，完全交给 Compose WindowInsets.ime 精确避让，
 *   根治 Android 15/HyperOS 默认 ADJUST_PAN 把弹层顶进状态栏并与 imePadding 双重抬升留空的问题；
 * - API 29 使用 SOFT_INPUT_ADJUST_RESIZE 保证 WindowInsetsCompat.ime 可用。
 */
internal object DialogWindowPolicyLogic {
    private const val API_R = 30
    private const val SOFT_INPUT_MASK_ADJUST = 0xF0
    private const val SOFT_INPUT_ADJUST_RESIZE = 0x10
    private const val SOFT_INPUT_ADJUST_NOTHING = 0x30
    private const val CUTOUT_SHORT_EDGES = 1
    private const val CUTOUT_ALWAYS = 3

    fun softInputMode(sdkInt: Int, currentSoftInputMode: Int): Int {
        val targetAdjust = if (sdkInt >= API_R) SOFT_INPUT_ADJUST_NOTHING else SOFT_INPUT_ADJUST_RESIZE
        return (currentSoftInputMode and SOFT_INPUT_MASK_ADJUST.inv()) or targetAdjust
    }

    fun cutoutMode(sdkInt: Int): Int =
        if (sdkInt >= API_R) CUTOUT_ALWAYS else CUTOUT_SHORT_EDGES

    fun shouldClearFitInsets(sdkInt: Int): Boolean = sdkInt >= API_R
}

/**
 * 真正的全屏 Edge-to-Edge 弹层窗口宿主（替代 Compose 默认 Dialog）：
 * - 以 windowIsFloating=false 全屏窗口承载内容，避免 Compose DialogLayout 按 screenHeightDp 裁切窗口；
 * - API 30+ 锁死 SOFT_INPUT_ADJUST_NOTHING + decorFitsSystemWindows=false，杜绝键盘弹出时窗口平移顶入状态栏或双重留空。
 */
@Composable
internal fun TheaterFullScreenDialog(
    onDismissRequest: () -> Unit,
    dismissOnBackPress: Boolean = true,
    content: @Composable () -> Unit,
) {
    val view = LocalView.current
    val layoutDirection = LocalLayoutDirection.current
    val isDark = LocalTheaterPalette.current.isDark
    val composition = rememberCompositionContext()
    val currentContent by rememberUpdatedState(content)
    val currentOnDismiss by rememberUpdatedState(onDismissRequest)

    val dialog = remember(view) {
        TheaterFullScreenDialogWrapper(
            onDismissRequest = { currentOnDismiss() },
            dismissOnBackPress = dismissOnBackPress,
            composeView = view,
            layoutDirection = layoutDirection,
            darkSystemBars = isDark,
        ).apply {
            setContent(composition) { currentContent() }
        }
    }

    DisposableEffect(dialog) {
        dialog.show()
        onDispose {
            dialog.dismiss()
            dialog.disposeComposition()
        }
    }

    SideEffect {
        dialog.updateParameters(
            onDismissRequest = currentOnDismiss,
            dismissOnBackPress = dismissOnBackPress,
            layoutDirection = layoutDirection,
            darkSystemBars = isDark,
        )
    }
}

@SuppressLint("ViewConstructor")
private class TheaterFullScreenDialogLayout(
    context: Context,
    override val window: Window,
) : AbstractComposeView(context), DialogWindowProvider {
    private var content: @Composable () -> Unit by mutableStateOf({})
    override var shouldCreateCompositionOnAttachedToWindow: Boolean = false
        private set

    fun setContent(parent: CompositionContext, content: @Composable () -> Unit) {
        setParentCompositionContext(parent)
        this.content = content
        shouldCreateCompositionOnAttachedToWindow = true
        createComposition()
    }

    @Composable
    override fun Content() {
        content()
    }
}

private class TheaterFullScreenDialogWrapper(
    private var onDismissRequest: () -> Unit,
    private var dismissOnBackPress: Boolean,
    composeView: View,
    layoutDirection: LayoutDirection,
    private var darkSystemBars: Boolean,
) : ComponentDialog(composeView.context, R.style.Theme_ZhijianTheater_FullScreenDialog) {

    private val dialogLayout: TheaterFullScreenDialogLayout

    init {
        val window = requireNotNull(window) { "Dialog has no window" }
        window.requestFeature(Window.FEATURE_NO_TITLE)
        window.setBackgroundDrawableResource(android.R.color.transparent)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setCancelable(false)
        setCanceledOnTouchOutside(false)

        dialogLayout = TheaterFullScreenDialogLayout(context, window).apply {
            id = View.generateViewId()
            clipChildren = false
        }
        (window.decorView as? ViewGroup)?.let(::disableClipping)
        setContentView(dialogLayout)
        dialogLayout.setViewTreeLifecycleOwner(composeView.findViewTreeLifecycleOwner())
        dialogLayout.setViewTreeViewModelStoreOwner(composeView.findViewTreeViewModelStoreOwner())
        dialogLayout.setViewTreeSavedStateRegistryOwner(composeView.findViewTreeSavedStateRegistryOwner())

        updateParameters(onDismissRequest, dismissOnBackPress, layoutDirection, darkSystemBars)
        configureWindowDecor()
        onBackPressedDispatcher.addCallback(this) {
            if (this@TheaterFullScreenDialogWrapper.dismissOnBackPress) {
                this@TheaterFullScreenDialogWrapper.onDismissRequest()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        configureWindowDecor()
        ensureWindowLayoutParams()
    }

    fun setContent(parent: CompositionContext, content: @Composable () -> Unit) {
        dialogLayout.setContent(parent, content)
    }

    fun updateParameters(
        onDismissRequest: () -> Unit,
        dismissOnBackPress: Boolean,
        layoutDirection: LayoutDirection,
        darkSystemBars: Boolean,
    ) {
        this.onDismissRequest = onDismissRequest
        this.dismissOnBackPress = dismissOnBackPress
        val barsChanged = this.darkSystemBars != darkSystemBars
        this.darkSystemBars = darkSystemBars
        val targetDirection = when (layoutDirection) {
            LayoutDirection.Ltr -> View.LAYOUT_DIRECTION_LTR
            LayoutDirection.Rtl -> View.LAYOUT_DIRECTION_RTL
        }
        if (dialogLayout.layoutDirection != targetDirection) {
            dialogLayout.layoutDirection = targetDirection
        }
        if (barsChanged) {
            window?.let { applySystemBarAppearance(it) }
        }
        ensureWindowLayoutParams()
    }

    fun disposeComposition() {
        dialogLayout.disposeComposition()
    }

    override fun cancel() {
        // 统一交由 onBackPressedDispatcher 与 Compose 蒙层点击驱动关闭
    }

    private fun configureWindowDecor() {
        val window = window ?: return
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        @Suppress("DEPRECATION")
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        @Suppress("DEPRECATION")
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        window.isNavigationBarContrastEnforced = false
        @Suppress("DEPRECATION")
        window.isStatusBarContrastEnforced = false
        applySystemBarAppearance(window)
    }

    private fun applySystemBarAppearance(window: Window) {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !darkSystemBars
            isAppearanceLightNavigationBars = !darkSystemBars
        }
    }

    private fun ensureWindowLayoutParams() {
        val window = window ?: return
        val attrs = window.attributes
        val targetCutout = DialogWindowPolicyLogic.cutoutMode(Build.VERSION.SDK_INT)
        var changed = false
        if (attrs.width != WindowManager.LayoutParams.MATCH_PARENT ||
            attrs.height != WindowManager.LayoutParams.MATCH_PARENT
        ) {
            attrs.width = WindowManager.LayoutParams.MATCH_PARENT
            attrs.height = WindowManager.LayoutParams.MATCH_PARENT
            changed = true
        }
        if (attrs.dimAmount != 0f) {
            attrs.dimAmount = 0f
            changed = true
        }
        if (attrs.layoutInDisplayCutoutMode != targetCutout) {
            attrs.layoutInDisplayCutoutMode = targetCutout
            changed = true
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && attrs.fitInsetsTypes != 0) {
            attrs.fitInsetsTypes = 0
            changed = true
        }
        if (changed) {
            window.attributes = attrs
        }
        val targetSoftInput = DialogWindowPolicyLogic.softInputMode(
            sdkInt = Build.VERSION.SDK_INT,
            currentSoftInputMode = window.attributes.softInputMode,
        )
        if (window.attributes.softInputMode != targetSoftInput) {
            window.setSoftInputMode(targetSoftInput)
            changed = true
        }
        if (changed) {
            ViewCompat.requestApplyInsets(window.decorView)
        }
    }

    private fun disableClipping(viewGroup: ViewGroup) {
        viewGroup.clipChildren = false
        if (viewGroup is TheaterFullScreenDialogLayout) return
        for (i in 0 until viewGroup.childCount) {
            (viewGroup.getChildAt(i) as? ViewGroup)?.let(::disableClipping)
        }
    }
}
