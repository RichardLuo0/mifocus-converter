package com.richardluo.mifocusconverter.notification

import android.os.Bundle
import org.json.JSONObject

/**
 * 小米焦点通知 / 超级岛参数（通知 extras 里的 `miui.focus.param`）解析后的统一模型。
 *
 * 输入有两套结构：
 * - 旧版焦点通知（v1）：字段直接放在根节点，例如高德打车；
 * - `{ "param_v2": { ... } }`（v2）：组件化模板。
 *
 * 两套结构分别由 [FocusParamV1] / [FocusParamV2] 解析，这里只负责入口分发和共享模型。
 */
data class FocusParam(
    val title: String? = null,
    val content: String? = null,
    /** 上岛 / 状态栏 chip 的极简文案，例如 "剩5分钟"、"2件包裹" */
    val chipText: String? = null,
    /** 岛里主要文字的颜色（`colorTitle` / `highlightColor`），不是通知主题色 */
    val titleColor: Int? = null,
    val business: String? = null,
    val updatable: Boolean = false,
    val progress: FocusProgress? = null,
    /** 大岛进度文本组件 `progressTextInfo.textInfo` 的前置小字 / 大字 / 后置小字 */
    val progressText: ProgressText? = null,
    /** 正文补充片段（如 v1 的距离描述、到达时间），按顺序用 ` · ` 拼到正文后 */
    val supplementTexts: List<String> = emptyList(),
    /** 指向 `miui.focus.pics` Bundle 中 Icon 的 key，按模板优先级排列 */
    val imageKeys: List<String> = emptyList(),
    /** 按钮：方式一是 `miui.focus.actions` 里的 key，方式二是内联的 actionInfo */
    val actions: List<FocusAction> = emptyList(),
) {
  companion object {
    const val EXTRA_PARAM = "miui.focus.param"
    const val EXTRA_PICS = "miui.focus.pics"
    const val EXTRA_ACTIONS = "miui.focus.actions"
    const val EXTRA_PIC_PREFIX = "miui.focus.pic_"

    /** 该通知是否携带小米焦点通知数据 */
    fun isFocusNotification(extras: Bundle?): Boolean {
      if (extras == null) return false
      if (extras.containsKey(EXTRA_PARAM) || extras.containsKey(EXTRA_PICS)) return true
      return extras.keySet().any { it.startsWith(EXTRA_PIC_PREFIX) }
    }

    fun parse(raw: String?): FocusParam? {
      if (raw.isNullOrBlank()) return null
      return runCatching {
        val root = JSONObject(raw)
        root.optJSONObject("param_v2")?.let { FocusParamV2.parse(root, it) }
            ?: FocusParamV1.parse(root)
      }
          .getOrNull()
    }
  }
}

/** 映射到 AOSP `ProgressStyle` 的进度信息 */
data class FocusProgress(
    /** 0..100 */
    val value: Int,
    val color: Int? = null,
    /** 分段数量，总长固定按 100 均分 */
    val segmentCount: Int = 1,
    /** 分段内部节点的位置，0..100 */
    val pointPositions: List<Int> = emptyList(),
)

/** 大岛进度文本组件里的文本信息 */
data class ProgressText(
    val frontTitle: String? = null,
    val title: String? = null,
    val content: String? = null,
)

/** 一个按钮：方式一（Bundle key）或方式二（内联 actionInfo） */
data class FocusAction(
    val key: String? = null,
    val title: String? = null,
    val iconKey: String? = null,
    val intentUri: String? = null,
    /** 1: url to activity，2: action to broadcast，3: action to service */
    val intentType: Int = 1,
)
