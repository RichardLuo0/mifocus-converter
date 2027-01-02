package com.richardluo.mifocusconverter.xposed

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Icon
import android.os.Binder
import android.os.Bundle
import android.provider.Telephony
import com.richardluo.mifocusconverter.BuildConfig
import com.richardluo.mifocusconverter.R
import com.richardluo.mifocusconverter.notification.LiveUpdateConverter
import com.richardluo.mifocusconverter.notification.SmsCode
import com.richardluo.mifocusconverter.reflect.ActivityThread
import com.richardluo.mifocusconverter.reflect.NotificationManagerService
import com.richardluo.mifocusconverter.utils.Logger.logD
import com.richardluo.mifocusconverter.utils.Logger.logE
import com.richardluo.mifocusconverter.utils.allMethods
import com.richardluo.mifocusconverter.utils.asType
import com.richardluo.mifocusconverter.utils.field
import com.richardluo.mifocusconverter.utils.getAs
import com.richardluo.mifocusconverter.utils.hookCompat
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModuleInterface
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap

/**
 * 默认短信应用的通知里出现「验证码 / 取货码」等关键字时，提取码并额外发一条独立的 Live Update 通知。
 *
 * 原短信通知完全不动，样式、自动取消、分组等行为保持原样。
 * 额外通知使用单独的静音渠道，带「复制 验证码」按钮；点击按钮不拉起任何应用进程，
 * 由 system_server 里动态注册的 receiver 直接把验证码写进剪贴板。
 */
class SmsCodeCopyHook : Hook {
  private companion object {
    const val ACTION_COPY_CODE = "com.richardluo.mifocusconverter.COPY_CODE"
    const val EXTRA_CODE = "code"

    const val EXTRA_TITLE = "android.title"
    const val EXTRA_TEXT = "android.text"
    const val EXTRA_BIG_TEXT = "android.bigText"
    const val EXTRA_SUB_TEXT = "android.subText"
    const val EXTRA_MESSAGES = "android.messages"

    /** 标记这条通知是我们自己额外发出的，避免再次触发 Hook */
    const val EXTRA_EXTRA_NOTIFICATION = "com.richardluo.mifocusconverter.extra_notification"

    const val EXTRA_CHANNEL_ID = "com.richardluo.mifocusconverter.sms_code"
    const val EXTRA_NOTIFICATION_TAG = "com.richardluo.mifocusconverter.sms_code"
    const val EXTRA_NOTIFICATION_ID = 0x53434F44

    const val FLAG_GROUP_SUMMARY = 0x200

    /** 拿不到默认短信应用时默认 Google 信息 */
    const val DEFAULT_SMS_PACKAGE = "com.google.android.apps.messaging"
  }

  @Volatile private var receiverRegistered = false
  private val silentChannelPkgs = ConcurrentHashMap.newKeySet<String>()

  private val copyReceiver =
      object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
          val code = intent.getStringExtra(EXTRA_CODE) ?: return
          context
              .getSystemService(ClipboardManager::class.java)
              ?.setPrimaryClip(ClipData.newPlainText("验证码", code))
        }
      }

  context(xposed: XposedInterface)
  override fun onHookSystem(param: XposedModuleInterface.SystemServerStartingParam) {
    val method =
        NotificationManagerService.getEnqueueNotificationInternalM(param.classLoader) ?: return
    val notificationIndex =
        method.parameterTypes.indexOfFirst { Notification::class.java.isAssignableFrom(it) }
    val pkgIndex = if (method.parameterTypes.firstOrNull() == String::class.java) 0 else -1
    val contextField = NotificationManagerService.getClazz(param.classLoader)?.field("mContext")

    // enqueueNotificationInternal(pkg, opPkg, callingUid, callingPid, tag, id, notification, ...)
    // 第三个 String 参数是 tag，紧跟其后的 int 是 id
    val tagIndex =
        method.parameterTypes.withIndex().filter { it.value == String::class.java }.getOrNull(2)?.index
            ?: -1
    val idIndex =
        if (
            tagIndex >= 0 &&
                tagIndex + 1 < method.parameterTypes.size &&
                method.parameterTypes[tagIndex + 1] == Int::class.javaPrimitiveType
        ) {
          tagIndex + 1
        } else {
          -1
        }

    method.hookCompat {
      before {
        val notification = args.getOrNull(notificationIndex).asType<Notification>() ?: return@before
        val pkg = args.getOrNull(pkgIndex).asType<String>() ?: return@before
        val context = contextField?.getAs<Context>(thisObject) ?: return@before
        val nms = thisObject ?: return@before
        runCatching {
              handleSmsCode(
                  notification,
                  pkg,
                  context,
                  method,
                  nms,
                  args.toList(),
                  notificationIndex,
                  tagIndex,
                  idIndex,
              )
            }
            .onFailure { logE("handle sms code failed: $it") }
      }
    }
  }

  private val smsPackage: String by lazy {
    ActivityThread.systemContext()?.let {
      runCatching { Telephony.Sms.getDefaultSmsPackage(it) }.getOrNull()
    } ?: DEFAULT_SMS_PACKAGE
  }

  private fun handleSmsCode(
      notification: Notification,
      pkg: String,
      context: Context,
      method: Method,
      nms: Any,
      originalArgs: List<Any?>,
      notificationIndex: Int,
      tagIndex: Int,
      idIndex: Int,
  ) {
    // 严格只处理默认短信应用；拿不到默认短信应用时才默认 Google 信息
    if (pkg != smsPackage) return

    val extras = notification.extras
    if (extras?.getBoolean(EXTRA_EXTRA_NOTIFICATION, false) == true) return
    if (notification.flags and FLAG_GROUP_SUMMARY != 0) return

    val code = SmsCode.extract(textsOf(extras)) ?: return

    ensureReceiver(context)
    val channelId = resolveChannelId(nms, context, pkg, notification.channelId) ?: return
    val extra = buildExtraNotification(notification, extras, code, context, channelId)
    extra.extras?.putBoolean(EXTRA_EXTRA_NOTIFICATION, true)
    if (!LiveUpdateConverter.convertSmsCode(extra, pkg, code)) return

    if (
        tagIndex < 0 ||
            idIndex < 0 ||
            tagIndex >= originalArgs.size ||
            idIndex >= originalArgs.size ||
            notificationIndex !in originalArgs.indices
    ) {
      logD("$pkg: cannot locate enqueue args, skip extra notification")
      return
    }

    // 以短信应用的包名/uid 复用它的通知渠道和权限，直接走同一个 NMS 实例重新入队
    val newArgs = originalArgs.toMutableList()
    newArgs[tagIndex] = EXTRA_NOTIFICATION_TAG
    newArgs[idIndex] = EXTRA_NOTIFICATION_ID
    newArgs[notificationIndex] = extra
    method.invoke(nms, *newArgs.toTypedArray())
    logD("$pkg: posted extra live update for sms code $code")
  }

  private fun textsOf(extras: Bundle?): List<CharSequence> {
    if (extras == null) return emptyList()
    return buildList {
      extras.getCharSequence(EXTRA_TITLE)?.let(::add)
      extras.getCharSequence(EXTRA_TEXT)?.let(::add)
      extras.getCharSequence(EXTRA_BIG_TEXT)?.let(::add)
      extras.getCharSequence(EXTRA_SUB_TEXT)?.let(::add)
      // MessagingStyle 的最新一条通常在 EXTRA_TEXT，历史消息逐个补上（新的在前），
      // 这样新消息不含关键字时仍能找到之前的验证码 / 取货码
      messagesOf(extras).asReversed().forEach(::add)
    }
  }

  @Suppress("DEPRECATION")
  private fun messagesOf(extras: Bundle?): List<CharSequence> {
    val raw = extras?.getParcelableArray(EXTRA_MESSAGES) ?: return emptyList()
    return runCatching {
          Notification.MessagingStyle.Message.getMessagesFromBundleArray(raw).mapNotNull { it.text }
        }
        .getOrDefault(emptyList())
  }

  private fun resolveChannelId(
      nms: Any,
      context: Context,
      pkg: String,
      fallbackChannelId: String?,
  ): String? {
    if (pkg in silentChannelPkgs) return EXTRA_CHANNEL_ID
    val created =
        runCatching { createSilentChannel(nms, context, pkg) }
            .onFailure { logE("$pkg: create silent channel failed: $it") }
            .getOrDefault(false)
    if (created) {
      silentChannelPkgs.add(pkg)
      return EXTRA_CHANNEL_ID
    }
    logD("$pkg: fallback to original notification channel $fallbackChannelId")
    return fallbackChannelId
  }

  /**
   * 直接调用 NMS 的 PreferencesHelper 在短信应用包下创建静音渠道。
   * 声音由渠道决定，所以不能只靠通知里的 sound = null。
   */
  private fun createSilentChannel(nms: Any, context: Context, pkg: String): Boolean {
    val helper =
        nms.javaClass.field("mPreferencesHelper")?.getAs<Any>(nms)
            ?: run {
              logD("$pkg: mPreferencesHelper not found")
              return false
            }
    val method =
        helper.javaClass.allMethods("createNotificationChannel").firstOrNull { m ->
          m.parameterTypes.firstOrNull() == String::class.java &&
              m.parameterTypes.any { it == NotificationChannel::class.java }
        } ?: run {
          logD("$pkg: createNotificationChannel not found")
          return false
        }

    val uid = context.packageManager.getPackageUid(pkg, 0)
    // uid = userId * 100000 + appId（UserHandle.PER_USER_RANGE）
    val userId = uid / 100_000
    val channel =
        NotificationChannel(EXTRA_CHANNEL_ID, "验证码", NotificationManager.IMPORTANCE_DEFAULT)
            .apply {
              setSound(null, null)
              enableVibration(false)
              enableLights(false)
              setShowBadge(false)
            }

    // 按参数类型填充，兼容不同版本 PreferencesHelper 的参数个数（例如是否有 hasDndAccess）
    var intCount = 0
    val args = Array<Any?>(method.parameterTypes.size) { i ->
      val type = method.parameterTypes[i]
      when {
        type == String::class.java -> pkg
        type == NotificationChannel::class.java -> channel
        type == Int::class.javaPrimitiveType || type == Int::class.javaObjectType ->
            if (intCount++ == 0) uid else userId
        type == Boolean::class.javaPrimitiveType || type == Boolean::class.javaObjectType -> false
        else -> null
      }
    }
    method.invoke(helper, *args)
    logD("$pkg: created silent channel $EXTRA_CHANNEL_ID")
    return true
  }

  private fun buildExtraNotification(
      original: Notification,
      originalExtras: Bundle?,
      code: String,
      context: Context,
      channelId: String,
  ): Notification {
    val originalTitle = originalExtras?.getCharSequence(EXTRA_TITLE)
    val originalText =
        originalExtras?.getCharSequence(EXTRA_BIG_TEXT)
            ?: originalExtras?.getCharSequence(EXTRA_TEXT)
    val title = originalTitle?.takeIf { it.isNotBlank() } ?: "验证码"
    val bigText = originalText?.takeIf { it.isNotBlank() } ?: code

    val builder =
        Notification.Builder(context, channelId)
            .setSmallIcon(
                original.smallIcon
                    ?: Icon.createWithResource(
                        BuildConfig.APPLICATION_ID,
                        R.drawable.ic_content_copy,
                    )
            )
            .setContentTitle(title)
            .setContentText(code)
            .setStyle(Notification.BigTextStyle().bigText(bigText))
            .setOnlyAlertOnce(true)
    if (original.color != 0) builder.setColor(original.color)
    original.contentIntent?.let { builder.setContentIntent(it) }

    return builder.build().apply {
      actions = arrayOf(buildCopyAction(code, context))
      // 渠道已静音；这里再清掉通知自带的 sound/vibrate，兼容渠道创建失败退回原渠道的情况
      sound = null
      vibrate = null
    }
  }

  private fun ensureReceiver(context: Context) {
    if (receiverRegistered) return
    receiverRegistered = true
    // hook 跑在应用发通知的 binder 调用里，这里是 system context（包名 android），
    // 必须以 system_server 身份注册，否则会 "not allowed to send as package android"
    val token = Binder.clearCallingIdentity()
    try {
      context.registerReceiver(
          copyReceiver,
          IntentFilter(ACTION_COPY_CODE),
          Context.RECEIVER_NOT_EXPORTED,
      )
    } finally {
      Binder.restoreCallingIdentity(token)
    }
  }

  private fun buildCopyAction(code: String, context: Context): Notification.Action {
    val intent = Intent(ACTION_COPY_CODE).setPackage(context.packageName).putExtra(EXTRA_CODE, code)
    val pendingIntent = withSystemIdentity {
      PendingIntent.getBroadcast(
          context,
          code.hashCode(),
          intent,
          PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
      )
    }
    val icon = Icon.createWithResource(BuildConfig.APPLICATION_ID, R.drawable.ic_content_copy)
    return Notification.Action.Builder(icon, "复制", pendingIntent).build()
  }

  private inline fun <T> withSystemIdentity(block: () -> T): T {
    val token = Binder.clearCallingIdentity()
    return try {
      block()
    } finally {
      Binder.restoreCallingIdentity(token)
    }
  }
}
