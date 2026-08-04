package cn.xtay.sraiy.board

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var tvTitle: TextView
    private lateinit var tvBattery: TextView
    private lateinit var pbBattery: ProgressBar
    private lateinit var tvApp: TextView
    private lateinit var tvNetwork: TextView
    private lateinit var tvScreen: TextView
    private lateinit var tvAddress: TextView
    private lateinit var tvTime: TextView
    private lateinit var btnSendHeart: Button
    private lateinit var btnPullLocation: Button

    // 主 App 的包名，用于突破系统限制精准投递指令
    private val MAIN_APP_PACKAGE = "cn.xtay.sraiy"

    // 动态接收主 App 传来的所有数据
    private val dataReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                "cn.xtay.sraiy.api.RESP_STATUS" -> {
                    val jsonStr = intent.getStringExtra("data")
                    if (!jsonStr.isNullOrEmpty()) updateUI(jsonStr, intent.getBooleanExtra("is_online", false), intent.getLongExtra("last_update", 0L))
                }
                "cn.xtay.sraiy.ACTION_STATUS_UPDATE" -> {
                    val jsonStr = intent.getStringExtra("status_json")
                    if (!jsonStr.isNullOrEmpty()) updateUI(jsonStr, true, System.currentTimeMillis())
                }
                "cn.xtay.sraiy.ACTION_LOCATION_ACK" -> {
                    btnPullLocation.text = "📍 刷新定位"
                    btnPullLocation.isEnabled = true
                    if (intent.getStringExtra("status") == "success") {
                        val address = intent.getStringExtra("address") ?: "未知"
                        tvAddress.text = "📍 位置: $address"
                        Toast.makeText(context, "定位刷新成功", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, "对方定位失败", Toast.LENGTH_SHORT).show()
                    }
                }
                "cn.xtay.sraiy.ACTION_HEART_ACK" -> {
                    btnSendHeart.text = "💖 发送魔法"
                    btnSendHeart.isEnabled = true
                    val status = intent.getStringExtra("status")
                    if (status == "success") {
                        Toast.makeText(context, "爱心魔法已在对方屏幕绽放！", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, "对方屏幕锁定或未响应", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvTitle = findViewById(R.id.tv_device_title)
        tvBattery = findViewById(R.id.tv_battery)
        pbBattery = findViewById(R.id.pb_battery)
        tvApp = findViewById(R.id.tv_app)
        tvNetwork = findViewById(R.id.tv_network)
        tvScreen = findViewById(R.id.tv_screen)
        tvAddress = findViewById(R.id.tv_address)
        tvTime = findViewById(R.id.tv_time)
        btnSendHeart = findViewById(R.id.btn_send_heart)
        btnPullLocation = findViewById(R.id.btn_pull_location)

        setupButtons()
    }

    private fun setupButtons() {
        btnSendHeart.setOnClickListener {
            btnSendHeart.text = "发送中..."
            btnSendHeart.isEnabled = false
            sendCommandToMainApp("cn.xtay.sraiy.api.CMD_HEART")

            // 10秒超时复位
            it.postDelayed({
                if (!btnSendHeart.isEnabled) {
                    btnSendHeart.text = "💖 发送魔法"
                    btnSendHeart.isEnabled = true
                    Toast.makeText(this, "发送超时，对方可能离线或网络拥堵", Toast.LENGTH_SHORT).show()
                }
            }, 10000)
        }

        btnPullLocation.setOnClickListener {
            btnPullLocation.text = "呼叫GPS..."
            btnPullLocation.isEnabled = false
            sendCommandToMainApp("cn.xtay.sraiy.api.CMD_LOCATION")

            // 15秒超时复位
            it.postDelayed({
                if (!btnPullLocation.isEnabled) {
                    btnPullLocation.text = "📍 刷新定位"
                    btnPullLocation.isEnabled = true
                    Toast.makeText(this, "请求超时，未收到回执", Toast.LENGTH_SHORT).show()
                }
            }, 15000)
        }
    }

    private fun sendCommandToMainApp(action: String) {
        val intent = Intent(action)
        intent.setPackage(MAIN_APP_PACKAGE)
        sendBroadcast(intent)
    }

    override fun onResume() {
        super.onResume()
        val filter = IntentFilter().apply {
            addAction("cn.xtay.sraiy.api.RESP_STATUS")
            addAction("cn.xtay.sraiy.ACTION_STATUS_UPDATE")
            addAction("cn.xtay.sraiy.ACTION_LOCATION_ACK")
            addAction("cn.xtay.sraiy.ACTION_HEART_ACK")
        }
        ContextCompat.registerReceiver(this, dataReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
        sendCommandToMainApp("cn.xtay.sraiy.api.REQ_STATUS")
    }

    override fun onPause() {
        super.onPause()
        try { unregisterReceiver(dataReceiver) } catch (e: Exception) {}
    }

    private fun updateUI(jsonStr: String, isOnline: Boolean, updateTime: Long) {
        try {
            val data = JSONObject(jsonStr)

            // 1. 标题与在线状态 (保留当前已有的设备名，避免被空数据覆盖)
            val currentTitle = tvTitle.text.toString().substringBefore(" (").ifEmpty { "📱 关联设备" }
            val newTitle = if (data.has("device_name")) "📱 " + data.optString("device_name") else currentTitle
            tvTitle.text = "$newTitle (${if (isOnline) "🟢 在线" else "💤 离线"})"

            // 2. 电量与充电状态 (仅当存在电量数据时才刷新)
            if (data.has("battery")) {
                val rawBattery = data.optInt("battery", 0)
                val isCharging = rawBattery > 100
                val actualBattery = if (isCharging) rawBattery - 100 else rawBattery

                pbBattery.progress = actualBattery
                if (isCharging) {
                    tvBattery.text = "⚡ 正在充电: $actualBattery%"
                    tvBattery.setTextColor(Color.parseColor("#F39C12"))
                    pbBattery.progressTintList = ColorStateList.valueOf(Color.parseColor("#F39C12"))
                } else {
                    tvBattery.text = "🔋 当前电量: $actualBattery%"
                    val colorStr = if (actualBattery <= 20) "#E74C3C" else "#4CAF50"
                    tvBattery.setTextColor(Color.parseColor(colorStr))
                    pbBattery.progressTintList = ColorStateList.valueOf(Color.parseColor(colorStr))
                }
            }

            // 3. 前台应用
            if (data.has("current_app")) {
                tvApp.text = "📊 前台: ${data.optString("current_app")}"
            }

            // 4. 网络状态
            if (data.has("network")) {
                tvNetwork.text = "🛜 网络: ${data.optString("network")}"
            }

            // 5. 屏幕状态
            if (data.has("screen_on")) {
                val screenOn = parseBoolean(data.opt("screen_on"))
                tvScreen.text = if (screenOn) "🔆 亮屏" else "🌙 息屏"
                tvScreen.setTextColor(if (screenOn) Color.parseColor("#F39C12") else Color.parseColor("#7F8C8D"))
            }

            // 6. 位置信息
            if (data.has("address")) {
                val address = data.optString("address", "未知")
                if (address != "未知") tvAddress.text = "📍 位置: $address"
            }

            // 7. 更新时间始终刷新
            val timeStr = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()).format(Date(updateTime))
            tvTime.text = "⏱️ 同步于: $timeStr"

        } catch (e: Exception) {
            // 解析异常时静默处理，绝对不破坏现有界面
            e.printStackTrace()
        }
    }

    private fun parseBoolean(value: Any?): Boolean = when (value) {
        is Boolean -> value; is Int -> value == 1; is Long -> value == 1L; is String -> value == "1" || value == "true"; else -> false
    }
}