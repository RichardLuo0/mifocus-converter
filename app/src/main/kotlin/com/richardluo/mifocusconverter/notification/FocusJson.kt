package com.richardluo.mifocusconverter.notification

import androidx.core.graphics.toColorInt
import org.json.JSONArray
import org.json.JSONObject

internal fun JSONObject.str(key: String): String? =
    optString(key).takeIf { it.isNotBlank() && it != "null" }

internal fun JSONObject.progress(): Int? = optInt("progress", -1).takeIf { it in 0..100 }

internal fun JSONObject.progressText(): ProgressText? {
  val frontTitle = str("frontTitle")
  val title = str("title")
  val content = str("content")
  if (frontTitle == null && title == null && content == null) return null
  return ProgressText(frontTitle, title, content)
}

internal fun firstNotBlank(vararg values: String?): String? = values.firstOrNull {
  !it.isNullOrBlank()
}

internal fun String.toColor(): Int? = runCatching { toColorInt() }.getOrNull()

/** 大岛 B 区：图文组件 / 定宽数字 / 等宽数字 / 进度文本 */
internal fun JSONObject.rightText(): Pair<String?, String?>? {
  val right = optJSONObject("imageTextInfoRight")
  if (right != null) {
    val textInfo = right.optJSONObject("textInfo")
    if (textInfo != null) return textInfo.str("title") to textInfo.str("content")
    val digit =
        right.optJSONObject("fixedWidthDigitInfo")
            ?: right.optJSONObject("sameWidthDigitInfo")
            ?: right.optJSONObject("progressTextInfo")?.optJSONObject("textInfo")
    return digit?.str("digit")?.let { it to digit.str("content") }
  }
  // 旧版 param_island 会把 sameWidthDigitInfo / fixedWidthDigitInfo 直接放在 bigIslandArea 下
  val directDigit =
      optJSONObject("fixedWidthDigitInfo")
          ?: optJSONObject("sameWidthDigitInfo")
          ?: optJSONObject("progressTextInfo")?.optJSONObject("textInfo")
  return directDigit?.str("digit")?.let { it to directDigit.str("content") }
}

/** 按模板优先级挑可用的图片：封面 > 头像 > 新图文 > 赛事 > 大岛 > 识别图形 > 功能图标 > 小岛 */
internal fun buildImageKeys(v2: JSONObject, island: JSONObject?): List<String> {
  val bigArea = island?.optJSONObject("bigIslandArea")
  val smallArea = island?.optJSONObject("smallIslandArea")
  return listOfNotNull(
      v2.optJSONObject("coverInfo")?.str("picCover"),
      v2.optJSONObject("chatInfo")?.str("picProfile"),
      v2.optJSONObject("iconTextInfo")?.optJSONObject("animIconInfo")?.str("src"),
      v2.optJSONObject("competitionIconTextInfo")?.str("compIcon"),
      bigArea?.optJSONObject("imageTextInfoLeft")?.optJSONObject("picInfo")?.str("pic"),
      bigArea?.optJSONObject("picInfo")?.str("pic"),
      bigArea?.optJSONObject("imageTextInfoRight")?.optJSONObject("picInfo")?.str("pic"),
      v2.optJSONObject("picInfo")?.str("pic"),
      v2.optJSONObject("baseInfo")?.str("picFunction"),
      v2.optJSONObject("highlightInfo")?.str("picFunction"),
      smallArea?.optJSONObject("picInfo")?.str("pic"),
      smallArea?.optJSONObject("combinePicInfo")?.optJSONObject("picInfo")?.str("pic"),
      // v1 焦点通知：图片 key 直接写在根节点（aodPic / tickerPic）
      v2.str("aodPic"),
      v2.str("tickerPic"),
  )
}

/**
 * `actions` 有两种写法：
 * - `{ "action": "miui.focus.action_1_v2" }`：key 指向 `miui.focus.actions` 里的 Notification.Action
 * - `{ "actionTitle": ..., "actionIcon": ..., "actionIntent": ..., "actionIntentType": 1|2|3 }`：
 *   内联 两者可同时存在（取方式一的 Icon/Title + 方式二的 PendingIntent）。
 */
internal fun JSONArray?.actions(): List<FocusAction> {
  if (this == null) return emptyList()
  return (0 until length()).mapNotNull { i ->
    val item =
        ((opt(i) as? JSONObject)?.let { it.optJSONObject("actionInfo") ?: it })
            ?: return@mapNotNull null
    FocusAction(
            key = item.str("action"),
            title = item.str("actionTitle"),
            iconKey = item.str("actionIcon"),
            intentUri = item.str("actionIntent"),
            intentType = item.optInt("actionIntentType", 1),
        )
        .takeIf { it.key != null || it.intentUri != null }
  }
}
