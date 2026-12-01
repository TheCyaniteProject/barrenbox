package dev.barrenbox

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class PhoneSensors(context: Context, private val deliver: (JSONObject) -> Unit) {
    private val manager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val thread = HandlerThread("BarrenSensors").apply { start() }
    private val worker = Handler(thread.looper)
    private val main = Handler(Looper.getMainLooper())
    private val types = mapOf(
        1 to Pair("accelerometer", "m/s²"), 10 to Pair("linearAcceleration", "m/s²"), 9 to Pair("gravity", "m/s²"),
        4 to Pair("gyroscope", "rad/s"), 16 to Pair("gyroscopeUncalibrated", "rad/s"),
        2 to Pair("magneticField", "µT"), 14 to Pair("magneticFieldUncalibrated", "µT"),
        11 to Pair("rotationVector", "unitless"), 15 to Pair("gameRotationVector", "unitless"), 20 to Pair("geomagneticRotationVector", "unitless"),
        5 to Pair("light", "lux"), 6 to Pair("pressure", "hPa"), 8 to Pair("proximity", "cm"),
        13 to Pair("ambientTemperature", "°C"), 12 to Pair("relativeHumidity", "%"), 36 to Pair("hingeAngle", "degrees")
    )
    private val available = manager.getSensorList(Sensor.TYPE_ALL).filter { types.containsKey(it.type) }.mapIndexed { i, sensor -> "sensor-$i" to sensor }.toMap()
    private data class Watch(val id: String, val app: String, val epoch: Int, val client: String, val listener: SensorEventListener, val sensor: Sensor, val period: Int, val samples: MutableList<JSONObject> = mutableListOf())
    private val watches = mutableMapOf<String, Watch>()
    @Volatile private var paused = false
    private var scheduled = false

    fun list(): JSONArray = JSONArray().also { result -> available.forEach { (id, sensor) ->
        result.put(JSONObject().put("id", id).put("type", types.getValue(sensor.type).first).put("name", sensor.name).put("vendor", sensor.vendor)
            .put("units", types.getValue(sensor.type).second).put("resolution", sensor.resolution.toDouble()).put("maxRange", sensor.maximumRange.toDouble())
            .put("minDelayUs", sensor.minDelay).put("maxRateHz", if (sensor.minDelay > 0) minOf(200.0, 1000000.0 / sensor.minDelay) else JSONObject.NULL))
    } }

    fun watch(app: String, epoch: Int, client: String, selector: String, rate: Double): String {
        val period = BridgeValidation.sensorPeriod(rate)
        val sensor = available[selector] ?: available.values.firstOrNull { types[it.type]?.first == selector }
            ?: throw BridgeError("NotFoundError", "Sensor is not available on this phone: $selector")
        if (watches.size >= 32) throw BridgeError("QuotaExceededError", "Stop an existing sensor watch before starting another")
        val id = UUID.randomUUID().toString()
        val listener = object : SensorEventListener {
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
            override fun onSensorChanged(event: SensorEvent) {
                if (paused) return
                val reading = JSONObject().put("timestamp", event.timestamp / 1000000.0).put("accuracy", event.accuracy).put("values", JSONArray(event.values.map { if (it.isFinite()) it.toDouble() else JSONObject.NULL }))
                synchronized(watches) {
                    val watch = watches[id] ?: return
                    if (watch.samples.size >= 256) watch.samples.removeAt(0)
                    watch.samples.add(reading)
                    if (!scheduled) { scheduled = true; main.postDelayed({ flush() }, 50) }
                }
            }
        }
        val watch = Watch(id, app, epoch, client, listener, sensor, period)
        synchronized(watches) { watches[id] = watch }
        if (!paused && !manager.registerListener(listener, sensor, period, worker)) {
            synchronized(watches) { watches.remove(id) }
            throw BridgeError("NotSupportedError", "The sensor could not be started")
        }
        return id
    }
    private fun flush() {
        val events = mutableListOf<JSONObject>()
        synchronized(watches) {
            scheduled = false
            watches.values.forEach { watch ->
                if (watch.samples.isNotEmpty()) {
                    events.add(JSONObject().put("appId", watch.app).put("epoch", watch.epoch).put("client", watch.client).put("watchId", watch.id).put("samples", JSONArray(watch.samples.toList())))
                    watch.samples.clear()
                }
            }
        }
        events.forEach(deliver)
    }
    fun stop(app: String, id: String): Boolean {
        val watch = synchronized(watches) { watches[id]?.takeIf { it.app == app }?.also { watches.remove(id) } } ?: return false
        manager.unregisterListener(watch.listener)
        return true
    }
    fun stopAll(app: String? = null, client: String? = null, error: String? = null) {
        val removed = synchronized(watches) { watches.values.filter { (app == null || it.app == app) && (client == null || it.client == client) }.also { items -> items.forEach { watches.remove(it.id) } } }
        removed.forEach { watch ->
            manager.unregisterListener(watch.listener)
            if (error != null) deliver(JSONObject().put("appId", watch.app).put("epoch", watch.epoch).put("client", watch.client).put("watchId", watch.id).put("error", JSONObject().put("name", "NotAllowedError").put("message", error)))
        }
    }
    fun pause() { paused = true; synchronized(watches) { watches.values.forEach { manager.unregisterListener(it.listener); it.samples.clear() } } }
    fun resume() { if (!paused) return; paused = false; synchronized(watches) { watches.values.forEach { manager.registerListener(it.listener, it.sensor, it.period, worker) } } }
    fun close() { stopAll(); main.removeCallbacksAndMessages(null); thread.quitSafely() }
}
