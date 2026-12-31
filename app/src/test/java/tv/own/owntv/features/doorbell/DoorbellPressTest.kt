package tv.own.owntv.features.doorbell

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DoorbellPressTest {
    private val ding = "event.front_door_ding"
    private val sensor = "binary_sensor.front_door_ding"

    private fun now(id: String, state: String) = JSONObject("""{"a":{"$id":{"s":"$state","a":{},"lc":1.5}}}""")
    private fun change(id: String, state: String) = JSONObject("""{"c":{"$id":{"+":{"s":"$state","lc":2.5}}}}""")

    @Test
    fun `a new time on the doorbell event is a press, the one it starts with is not`() {
        val detector = DoorbellPressDetector(ding)
        assertFalse(detector.isPress(now(ding, "2026-12-29T10:00:00.000+00:00")))
        assertTrue(detector.isPress(change(ding, "2026-12-29T10:05:00.000+00:00")))
        assertTrue(detector.isPress(change(ding, "2026-12-29T10:06:00.000+00:00")))
    }

    @Test
    fun `the first press ever counts`() {
        val detector = DoorbellPressDetector(ding)
        detector.isPress(now(ding, "unknown"))
        assertTrue(detector.isPress(change(ding, "2026-12-29T10:05:00.000+00:00")))
    }

    @Test
    fun `coming back from unavailable is not a press`() {
        val detector = DoorbellPressDetector(ding)
        detector.isPress(now(ding, "2026-12-29T10:00:00.000+00:00"))
        assertFalse(detector.isPress(change(ding, "unavailable")))
        assertFalse(detector.isPress(change(ding, "2026-12-29T10:00:00.000+00:00")))
        assertTrue(detector.isPress(change(ding, "2026-12-29T10:09:00.000+00:00")))

        val offlineFirst = DoorbellPressDetector(ding)
        offlineFirst.isPress(now(ding, "unavailable"))
        assertFalse(offlineFirst.isPress(change(ding, "2026-12-29T10:00:00.000+00:00")))
    }

    @Test
    fun `a sensor is pressed when it goes from off to on`() {
        val detector = DoorbellPressDetector(sensor)
        assertFalse(detector.isPress(now(sensor, "off")))
        assertTrue(detector.isPress(change(sensor, "on")))
        assertFalse(detector.isPress(change(sensor, "off")))
        assertFalse(detector.isPress(change(sensor, "unavailable")))
        assertFalse(detector.isPress(change(sensor, "on")))
    }

    @Test
    fun `other entities and changes without a new state are ignored`() {
        val detector = DoorbellPressDetector(ding)
        detector.isPress(now(ding, "2026-12-29T10:00:00.000+00:00"))
        assertFalse(detector.isPress(change("event.back_door_ding", "2026-12-29T10:05:00.000+00:00")))
        assertFalse(detector.isPress(JSONObject("""{"c":{"$ding":{"+":{"lu":3.5,"a":{"friendly_name":"Front"}}}}}""")))
    }

    @Test
    fun `doorbells and cameras are found, and paired by name`() {
        val all = listOf(
            HaEntity("light.hall", "Hall", ""),
            HaEntity("event.front_door_motion", "Front door motion", "motion"),
            HaEntity(sensor, "Front door ding", "occupancy"),
            HaEntity("binary_sensor.building_door", "Building door", "door"),
            HaEntity(ding, "Front door ding", "doorbell"),
            HaEntity("camera.garden_live_view", "Garden", ""),
            HaEntity("camera.front_door_last_recording", "Front door last recording", ""),
            HaEntity("camera.front_door_live_view", "Front door live view", ""),
        )
        assertEquals(listOf(ding, sensor), doorbellsIn(all).map { it.id })
        val cameras = camerasIn(all)
        assertEquals(listOf("camera.front_door_live_view", "camera.garden_live_view"), cameras.map { it.id })
        assertEquals("camera.front_door_live_view", cameraFor(doorbellsIn(all).first(), cameras)?.id)
        assertNull(cameraFor(HaEntity("event.side_gate_ding", "Side gate", "doorbell"), cameras))
    }

    @Test
    fun `an address without a port is tried as typed and on Home Assistant's port`() {
        assertEquals(listOf("http://192.168.1.20:8123", "http://192.168.1.20"), haAddresses("192.168.1.20"))
        assertEquals(listOf("http://192.168.1.20", "http://192.168.1.20:8123"), haAddresses("http://192.168.1.20"))
        assertEquals(listOf("http://homeassistant.local", "http://homeassistant.local:8123"), haAddresses(" http://homeassistant.local/ "))
        assertEquals(listOf("https://home.example", "https://home.example:8123"), haAddresses("https://home.example/lovelace/0"))
        assertEquals(listOf("http://192.168.1.20:9000"), haAddresses("192.168.1.20:9000"))
        assertEquals(listOf("http://192.168.1.20"), haAddresses("http://192.168.1.20:80"))
        assertEquals(emptyList<String>(), haAddresses("  "))
        assertEquals(emptyList<String>(), haAddresses("not an address"))
    }

    @Test
    fun `sign-in moves on when the first address is not Home Assistant, and sends the password to the real one only`() {
        val other = FakeWeb { 404 to "" }
        // Answers the sign-in request, then turns the password down.
        val home = FakeWeb { path -> 200 to if (path.endsWith("/login_flow")) """{"flow_id":"f1"}""" else """{"type":"form","errors":{"base":"invalid_auth"}}""" }
        try {
            val failure = runCatching {
                kotlinx.coroutines.runBlocking { HomeAssistantClient().signIn(listOf(other.address, home.address), "tv", "secret", "app") }
            }.exceptionOrNull()
            assertTrue("$failure", failure is HaFailure.Refused)
            assertEquals(1, other.bodies.size)
            assertTrue(other.bodies.none { "secret" in it })
            assertEquals(2, home.bodies.size)
            assertTrue("secret" in home.bodies.last())
        } finally {
            other.close()
            home.close()
        }
    }

    /** A web server on this machine that answers each path with a status and a body, and keeps what it was sent. */
    private class FakeWeb(answer: (path: String) -> Pair<Int, String>) {
        val bodies = java.util.concurrent.CopyOnWriteArrayList<String>()
        private val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                bodies += exchange.requestBody.readBytes().decodeToString()
                val (code, text) = answer(exchange.requestURI.path)
                val bytes = text.toByteArray()
                exchange.sendResponseHeaders(code, if (bytes.isEmpty()) -1 else bytes.size.toLong())
                if (bytes.isNotEmpty()) exchange.responseBody.write(bytes)
                exchange.close()
            }
            start()
        }
        val address = "http://127.0.0.1:${server.address.port}"
        fun close() = server.stop(0)
    }
}
