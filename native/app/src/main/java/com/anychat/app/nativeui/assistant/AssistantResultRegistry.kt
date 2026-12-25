package com.anychat.app.nativeui.assistant

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultContract
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityOptionsCompat
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

internal object AssistantResultRelay {
    private val nextCode = AtomicInteger(1000)
    private val callbacks = ConcurrentHashMap<Int, (Int, Intent?) -> Unit>()

    fun register(callback: (Int, Intent?) -> Unit): Int {
        val code = nextCode.getAndIncrement()
        callbacks[code] = callback
        return code
    }

    fun forget(code: Int) {
        callbacks.remove(code)
    }

    fun deliver(code: Int, resultCode: Int, data: Intent?) {
        callbacks.remove(code)?.invoke(resultCode, data)
    }
}

internal class AssistantResultRegistry(private val context: Context) : ActivityResultRegistry() {
    override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
        launch(requestCode, contract.createIntent(context, input))
    }

    override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I) {
        launch(requestCode, contract.createIntent(context, input))
    }

    private fun launch(requestCode: Int, target: Intent) {
        val code = AssistantResultRelay.register { resultCode, data ->
            dispatchResult(requestCode, resultCode, data)
        }
        val proxy = Intent(context, AssistantResultProxyActivity::class.java)
            .putExtra(AssistantResultProxyActivity.EXTRA_CODE, code)
            .putExtra(AssistantResultProxyActivity.EXTRA_INTENT, target)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        runCatching { context.startActivity(proxy) }.onFailure {
            AssistantResultRelay.forget(code)
            dispatchResult(requestCode, Activity.RESULT_CANCELED, null)
        }
    }
}

internal class AssistantResultRegistryOwner(private val context: Context) : ActivityResultRegistryOwner {
    override val activityResultRegistry: ActivityResultRegistry = AssistantResultRegistry(context)
}

class AssistantResultProxyActivity : ComponentActivity() {
    private var delivered = false

    private val launcher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val code = intent.getIntExtra(EXTRA_CODE, -1)
        delivered = true
        if (code >= 0) AssistantResultRelay.deliver(code, result.resultCode, result.data)
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        val code = intent.getIntExtra(EXTRA_CODE, -1)
        val target: Intent? = if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(EXTRA_INTENT, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_INTENT)
        }
        if (code < 0 || target == null) {
            finish()
            return
        }
        runCatching { launcher.launch(target) }.onFailure {
            delivered = true
            AssistantResultRelay.deliver(code, Activity.RESULT_CANCELED, null)
            finish()
        }
    }

    override fun onDestroy() {
        if (!delivered) {
            val code = intent.getIntExtra(EXTRA_CODE, -1)
            if (code >= 0) AssistantResultRelay.deliver(code, Activity.RESULT_CANCELED, null)
        }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_CODE = "result_code"
        const val EXTRA_INTENT = "result_intent"
    }
}
