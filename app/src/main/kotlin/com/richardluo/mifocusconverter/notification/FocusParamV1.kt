package com.richardluo.mifocusconverter.notification

import org.json.JSONObject

/**
 * 旧版焦点通知（v1）：字段直接在 [param] 根节点。
 *
 * 高德打车示例：`title` / `content` / `progress` / `progressCount` / `colorDesc` / `ticker`，
 * 以及旧结构的 `param_island`。
 */
internal object FocusParamV1 {
  fun parse(param: JSONObject): FocusParam {
    val island = param.optJSONObject("param_island") ?: param.optJSONObject("paramIsland")
    val bigArea = island?.optJSONObject("bigIslandArea")
    val leftTextInfo = bigArea?.optJSONObject("imageTextInfoLeft")?.optJSONObject("textInfo")

    return FocusParam(
        title = firstNotBlank(param.str("title"), leftTextInfo?.str("title")),
        content = firstNotBlank(param.str("content"), leftTextInfo?.str("content")),
        chipText =
            firstNotBlank(
                leftTextInfo?.str("title"),
                leftTextInfo?.str("content"),
                bigArea?.rightText()?.first,
                param.str("ticker"),
                island?.str("aodTitle"),
                param.str("shortTitle"),
            ),
        titleColor =
            firstNotBlank(param.str("colorTitle"), param.str("highlightColor"))?.toColor(),
        business = param.str("business"),
        updatable = param.optBoolean("updatable", false),
        progress = parseProgress(param),
        progressText =
            bigArea
                ?.optJSONObject("progressTextInfo")
                ?.optJSONObject("textInfo")
                ?.progressText(),
        supplementTexts =
            listOfNotNull(
                firstNotBlank(
                    param.str("des"),
                    param.str("desc1"),
                    bigArea?.digitText(),
                    param.str("shortTitle"),
                ),
                param.str("shortContent"),
            ),
        imageKeys = buildImageKeys(param, island),
        actions = param.optJSONArray("actions").actions(),
    )
  }

  private fun JSONObject.digitText(): String? {
    val digitInfo =
        optJSONObject("sameWidthDigitInfo")
            ?: optJSONObject("imageTextInfoRight")?.optJSONObject("sameWidthDigitInfo")
            ?: optJSONObject("fixedWidthDigitInfo")
            ?: optJSONObject("imageTextInfoRight")?.optJSONObject("fixedWidthDigitInfo")
            ?: return null
    val digit = digitInfo.str("digit") ?: return null
    return digit + (digitInfo.str("content") ?: "")
  }

  private fun parseProgress(param: JSONObject): FocusProgress? {
    val value = param.progress() ?: return null
    // colorDesc 在旧模板里同时用来给进度条和节点染色；colorProgress 若存在则优先
    // val color =
    //     param.str("colorProgress")?.toColor() ?: param.str("colorDesc")?.toColor()
    // progressCount > 1 时旧模板拆成两条 max=50 的进度条，节点在 50% 和 100%（100% 系统不画）
    val segmented = param.optInt("progressCount", 1) > 1
    return FocusProgress(
        value = value,
        // color = color,
        segmentCount = if (segmented) 2 else 1,
        pointPositions = if (segmented) listOf(50) else emptyList(),
    )
  }
}
