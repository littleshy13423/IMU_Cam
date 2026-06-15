package com.example.imu_cam.rtk

import com.example.imu_cam.model.LocationInfo
import com.example.imu_cam.model.TimestampSensor
import java.util.concurrent.CopyOnWriteArrayList

data class RtkLocation(
    val latitude: Double,
    val longitude: Double,
    val altitude: Double?,
)

sealed class RtkLogEvent {
    abstract val timeUsec: Long
    abstract val source: String

    data class Location(
        override val timeUsec: Long,
        val latitude: Double,
        val longitude: Double,
        val altitude: Double?,
        val rawNmea: String? = null,
        override val source: String = "rtk",
    ) : RtkLogEvent()

    data class Heading(
        override val timeUsec: Long,
        val headingDeg: Double,
        val rawNmea: String? = null,
        override val source: String = "rtk",
    ) : RtkLogEvent()

    data class HeadingState(
        override val timeUsec: Long,
        val state: String,
        val rawNmea: String? = null,
        override val source: String = "rtk",
    ) : RtkLogEvent()
}

class RtkDataManager private constructor() {

    val orientationList = CopyOnWriteArrayList<TimestampSensor>()
    val headingStateList = CopyOnWriteArrayList<String>()

    private val rtkEventListeners = java.util.concurrent.CopyOnWriteArraySet<(RtkLogEvent) -> Unit>()

    @Volatile
    var bluetoothLocation: RtkLocation? = null
        private set

    @Volatile
    var latestGgaString: String? = null
        private set

    @Volatile
    var isBluetoothStarted: Boolean = false
        private set

    @Volatile
    var connectionMessage: String = "未连接"
        private set

    fun onBluetoothStarted(message: String = "蓝牙已连接") {
        isBluetoothStarted = true
        connectionMessage = message
    }

    fun onBluetoothStopped(message: String = "未连接") {
        isBluetoothStarted = false
        connectionMessage = message
    }

    fun updateConnectionMessage(message: String) {
        connectionMessage = message
    }

    fun ingestNmeaLine(line: String) {
        val trimmed = line.trim()
        if (!trimmed.startsWith("$")) return
        when {
            trimmed.contains("GGA") -> parseGga(trimmed)
            trimmed.contains("HDT") -> parseHdt(trimmed)
            trimmed.contains("HEADINGA") -> parseHeadingState(trimmed)
        }
    }

    fun latestHeadingDeg(): Double? {
        val last = orientationList.lastOrNull() ?: return null
        return normalizeDegrees(last.x)
    }

    fun latestHeadingState(): String? = headingStateList.lastOrNull()

    fun isRtkOrientationAvailable(): Boolean {
        return isBluetoothStarted && orientationList.isNotEmpty()
    }

    fun buildLocationInfo(): LocationInfo? {
        val location = bluetoothLocation ?: return null
        return LocationInfo(
            latitude = location.latitude,
            longitude = location.longitude,
            altitude = location.altitude,
            source = "rtk",
        )
    }

    fun filterOrientationForCapture(): List<TimestampSensor> = orientationList.toList()

    fun addRtkEventListener(listener: (RtkLogEvent) -> Unit) {
        rtkEventListeners.add(listener)
    }

    fun removeRtkEventListener(listener: (RtkLogEvent) -> Unit) {
        rtkEventListeners.remove(listener)
    }

    fun clear() {
        orientationList.clear()
        headingStateList.clear()
        bluetoothLocation = null
        latestGgaString = null
    }

    private fun parseGga(sentence: String) {
        latestGgaString = sentence
        val parts = sentence.split(",")
        if (parts.size < 6) return
        val lat = nmeaToDecimal(parts[2], parts[3]) ?: return
        val lon = nmeaToDecimal(parts[4], parts[5]) ?: return
        val alt = parts.getOrNull(9)?.toDoubleOrNull()
        bluetoothLocation = RtkLocation(lat, lon, alt)
        notifyRtkEvent(
            RtkLogEvent.Location(
                timeUsec = System.currentTimeMillis() * 1000L,
                latitude = lat,
                longitude = lon,
                altitude = alt,
                rawNmea = sentence,
            ),
        )
    }

    private fun parseHdt(sentence: String) {
        val parts = sentence.split(",")
        if (parts.size < 2) return
        val heading = parts[1].toDoubleOrNull() ?: return
        val azimuth = heading + 90.0
        val normalized = normalizeDegrees(azimuth)
        val sample = TimestampSensor(
            timeUsec = System.currentTimeMillis() * 1000L,
            x = normalized,
            y = 0.0,
            z = 0.0,
        )
        orientationList.add(sample)
        trimList(orientationList)
        notifyRtkEvent(
            RtkLogEvent.Heading(
                timeUsec = sample.timeUsec,
                headingDeg = normalized,
                rawNmea = sentence,
            ),
        )
    }

    private fun parseHeadingState(sentence: String) {
        val state = when {
            sentence.contains("NARROW_INT") -> "NARROW_INT"
            sentence.contains("NARROW_FLOAT") -> "NARROW_FLOAT"
            sentence.contains("NONE") -> "NONE"
            else -> sentence.substringAfter(";").substringBefore("*").ifBlank { "UNKNOWN" }
        }
        headingStateList.add(state)
        trimList(headingStateList)
        notifyRtkEvent(
            RtkLogEvent.HeadingState(
                timeUsec = System.currentTimeMillis() * 1000L,
                state = state,
                rawNmea = sentence,
            ),
        )
    }

    private fun notifyRtkEvent(event: RtkLogEvent) {
        rtkEventListeners.forEach { listener ->
            runCatching { listener(event) }
        }
    }

    private fun nmeaToDecimal(value: String, direction: String): Double? {
        if (value.isBlank()) return null
        val dotIndex = value.indexOf('.')
        if (dotIndex < 2) return null
        val degrees = value.substring(0, dotIndex - 2).toDoubleOrNull() ?: return null
        val minutes = value.substring(dotIndex - 2).toDoubleOrNull() ?: return null
        var decimal = degrees + minutes / 60.0
        if (direction == "S" || direction == "W") {
            decimal *= -1
        }
        return decimal
    }

    private fun <T> trimList(list: MutableList<T>, maxSize: Int = 500) {
        while (list.size > maxSize) {
            list.removeAt(0)
        }
    }

    companion object {
        @Volatile
        private var instance: RtkDataManager? = null

        fun getInstance(): RtkDataManager {
            return instance ?: synchronized(this) {
                instance ?: RtkDataManager().also { instance = it }
            }
        }

        private fun normalizeDegrees(value: Double): Double {
            var angle = value % 360.0
            if (angle < 0) angle += 360.0
            return angle
        }
    }
}
