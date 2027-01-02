package com.richardluo.mifocusconverter.notification

import kotlin.math.abs

/** 从短信文案里提取验证码 / 取货码等 */
object SmsCode {
  private const val PREFERRED_LENGTH = 6
  private const val MIN_LENGTH = 4
  private const val MAX_LENGTH = 8

  /** 会触发提取的关键字；不同短信的叫法可能不同，可按需补充 */
  private val KEYWORDS =
      listOf(
          "验证码",
          "校验码",
          "动态码",
          "短信码",
          "取货码",
          "取件码",
          "取餐码",
          "取药码",
          "提货码",
          "预约码",
          "排队码",
          "核销码",
      )

  /**
   * 关键字后紧跟的候选码：字母数字，允许用 - 分段（如取货码 1-10-132）。
   * 关键字和码之间可以有空白、冒号或「是/为」等连接词。
   */
  private val KEYWORD_TOKEN =
      Regex(
          """(?:${KEYWORDS.joinToString("|")})[\s:：是为,，、]*([A-Za-z0-9]+(?:[-－—–][A-Za-z0-9]+)*)"""
      )

  /** 兜底：文案里出现关键字、但码不在关键字后面时，取 4~8 位独立数字 */
  private val DIGITS = Regex("""(?<!\d)\d{4,8}(?!\d)""")

  fun extract(texts: List<CharSequence>): String? =
      texts.firstNotNullOfOrNull { extractFrom(it.toString()) }

  private fun extractFrom(content: String): String? {
    val candidates = KEYWORD_TOKEN.findAll(content).map { it.groupValues[1] }.filter(::isPlausible)
    return candidates.minByOrNull { abs(compact(it).length - PREFERRED_LENGTH) }
        ?: if (KEYWORDS.any { content.contains(it) }) {
          DIGITS.findAll(content)
              .map { it.value }
              .minByOrNull { abs(it.length - PREFERRED_LENGTH) }
        } else {
          null
        }
  }

  private fun isPlausible(token: String): Boolean = compact(token).length in MIN_LENGTH..MAX_LENGTH

  private fun compact(token: String): String = token.filter { it.isLetterOrDigit() }
}
