package com.richardluo.mifocusconverter.notification

import org.json.JSONObject

/**
 * `{ "param_v2": { ... } }`（OS2 / OS3）焦点通知 / 超级岛。
 *
 * 展开态模板里的数据分散在不同组件对象里（baseInfo / chatInfo / highlightInfo / coverInfo /
 * iconTextInfo / competitionIconTextInfo / highlightInfoV3 / multiProgressInfo / hintInfo），
 * 这里按模板库的组件优先级逐个尝试，取第一个有内容的。
 */
internal object FocusParamV2 {
  fun parse(root: JSONObject, v2: JSONObject): FocusParam {
    val island = v2.optJSONObject("param_island") ?: v2.optJSONObject("paramIsland")
    val bigArea = island?.optJSONObject("bigIslandArea")
    val leftTextInfo = bigArea?.optJSONObject("imageTextInfoLeft")?.optJSONObject("textInfo")

    val mainText = TEXT_COMPONENTS.firstNotNullOfOrNull { component ->
      val obj = v2.optJSONObject(component.key) ?: return@firstNotNullOfOrNull null
      val title = obj.str(component.title)
      val content = component.content?.let { obj.str(it) }
      if (title == null && content == null) null else title to content
    }

    return FocusParam(
        title = firstNotBlank(mainText?.first, leftTextInfo?.str("title"), root.str("title")),
        content =
            firstNotBlank(
                mainText?.second,
                leftTextInfo?.str("content"),
                root.str("content"),
            ),
        chipText =
            firstNotBlank(
                leftTextInfo?.str("title"),
                leftTextInfo?.str("content"),
                bigArea?.rightText()?.first,
                v2.optJSONObject("hintInfo")?.str("title"),
                v2.str("ticker"),
                island?.str("aodTitle"),
            ),
        titleColor =
            firstNotBlank(
                    v2.optJSONObject("baseInfo")?.str("colorTitle"),
                    v2.str("colorTitle"), // v1 焦点通知：颜色直接在根节点
                    v2.str("highlightColor"),
                )
                ?.toColor(),
        business = v2.str("business"),
        updatable = v2.optBoolean("updatable", false),
        progress = findProgress(v2, island),
        progressText =
            bigArea
                ?.optJSONObject("progressTextInfo")
                ?.optJSONObject("textInfo")
                ?.progressText(),
        imageKeys = buildImageKeys(v2, island),
        actions = v2.optJSONArray("actions").actions(),
    )
  }

  /** 展开态模板里的主文本组件，按优先级排列 */
  private val TEXT_COMPONENTS =
      listOf(
          TextComponent("baseInfo", "title", "content"),
          TextComponent("chatInfo", "title", "content"),
          TextComponent("highlightInfo", "title", "content"),
          TextComponent("iconTextInfo", "title", "content"),
          TextComponent("coverInfo", "title", "content"),
          TextComponent("competitionIconTextInfo", "title", "content"),
          TextComponent("highlightInfoV3", "primaryText", "secondaryText"),
          TextComponent("multiProgressInfo", "title", null),
          TextComponent("hintInfo", "title", "content"),
      )

  private class TextComponent(val key: String, val title: String, val content: String?)

  private fun findProgress(v2: JSONObject, island: JSONObject?): FocusProgress? {
    val bigArea = island?.optJSONObject("bigIslandArea")
    v2.optJSONObject("progressInfo")?.let { info ->
      info.progress()?.let { value ->
        // val color =
        //     info.str("colorProgress")?.toColor() ?: info.str("colorProgressEnd")?.toColor()
        // return FocusProgress(value, color)
        return FocusProgress(value)
      }
    }
    v2.optJSONObject("multiProgressInfo")?.let { info ->
      info.progress()?.let { value ->
        val points = info.optInt("points", 0).coerceIn(0, 4)
        val positions =
            (1..points)
                .map { 100 * it / (points + 1) }
                .filter { it in 1..99 }
        return FocusProgress(
            value = value,
            // color = info.str("color")?.toColor(),
            segmentCount = 1,
            pointPositions = positions,
        )
      }
    }
    bigArea?.optJSONObject("progressTextInfo")?.optJSONObject("progressInfo")?.let { info ->
      info.progress()?.let { value ->
        // return FocusProgress(value, info.str("colorReach")?.toColor())
        return FocusProgress(value)
      }
    }
    v2.optJSONObject("baseInfo")?.progress()?.let { return FocusProgress(it) }
    return v2.optInt("progress", -1)
        .takeIf { it in 0..100 }
        ?.let { FocusProgress(it) }
  }
}
