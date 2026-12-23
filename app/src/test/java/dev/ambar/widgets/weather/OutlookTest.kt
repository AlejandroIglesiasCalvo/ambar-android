package dev.ambar.widgets.weather

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class OutlookTest {
    private val zone = ZoneId.of("Europe/Paris")
    private val day = LocalDate.of(2031, 7, 14)
    private fun at(hour: Int, minute: Int = 0, date: LocalDate = day) =
        date.atStartOfDay(zone).plusHours(hour.toLong()).plusMinutes(minute.toLong()).toInstant().toEpochMilli()

    private fun forecast(
        now: Long, date: LocalDate = day, place: String = "Demo", edit: JSONObject.() -> Unit = {}
    ): LocalWeather {
        val offset = zone.rules.getOffset(Instant.ofEpochMilli(now))
        val days = listOf(date.minusDays(1), date, date.plusDays(1))
        val daily = JSONObject()
            .put("time", JSONArray(days.map { it.atStartOfDay().toEpochSecond(offset) }))
            .put("weather_code", JSONArray(listOf(0, 0, 0)))
            .put("temperature_2m_min", JSONArray(listOf(5, 6, 7)))
            .put("temperature_2m_max", JSONArray(listOf(16, 17, 18)))
        val hourly = JSONObject()
            .put("time", JSONArray(List(48) { at(it, date = date) / 1000 }))
            .put("weather_code", JSONArray(List(48) { 0 }))
            .put("precipitation_probability", JSONArray(List(48) { 0 }))
            .put("precipitation", JSONArray(List(48) { 0.0 }))
            .put("wind_gusts_10m", JSONArray(List(48) { 25.0 }))
            .put("temperature_2m", JSONArray(List(48) { 12.0 }))
        val current = JSONObject().put("time", now / 1000).put("temperature_2m", 12).put("weather_code", 0)
        val body = JSONObject().put("timezone", zone.id).put("utc_offset_seconds", offset.totalSeconds)
            .put("current", current).put("daily", daily).put("hourly", hourly)
            .put("latitude", 11.123456).put("longitude", 12.654321).apply(edit)
        return Forecast.parse(body, place, now)
    }

    private fun JSONObject.hour(field: String, timestamp: Int, value: Any) {
        getJSONObject("hourly").getJSONArray(field).put(timestamp, value)
    }
    private fun JSONObject.daily(field: String, index: Int, value: Any) {
        getJSONObject("daily").getJSONArray(field).put(index, value)
    }

    @Test fun oneRequestAndOnlyProjectedWeatherInTheCache() {
        val query = requireNotNull(Cell.from(50.0, 10.0, 0)).endpoint().query
        for (part in listOf("timeformat=unixtime", "timezone=auto", "precipitation_probability",
            "precipitation,", "wind_gusts_10m", "temperature_2m", "past_days=1")) {
            assertTrue(part, query.contains(part))
        }
        val now = at(15)
        val data = forecast(now) {
            getJSONObject("current").put("weather_code", 97)
            daily("weather_code", 2, 97)
            hour("weather_code", 18, 97)
        }
        assertEquals("Tormenta", data.sky)
        assertTrue(data.tomorrow.contains("Tormenta"))
        val encoded = data.encode().toString()
        for (raw in listOf("latitude", "longitude", "11.123456", "12.654321", day.minusDays(1).toString())) {
            assertFalse(encoded.contains(raw))
        }
        val decoded = LocalWeather.decode(JSONObject(encoded), now + 1)
        assertEquals(data, decoded)
        assertEquals("Tormenta 17 h", decoded.outlook!!.rain(now))
        assertNull(LocalWeather.decode(JSONObject(encoded), now + WEATHER_LIMIT).outlook)
        assertNull(LocalWeather.decode(JSONObject(encoded).put("outlook", JSONObject()), now).outlook)
        val old = forecast(now) { remove("hourly") }
        assertTrue(old.available)
        assertNull(old.outlook)
        assertFalse(old.encode().has("outlook"))
    }

    @Test fun warningsUseTheBeginningOfEachPrecedingHour() {
        for ((code, level) in listOf(51 to 1, 63 to 1, 65 to 2, 82 to 2, 95 to 3, 97 to 3, 99 to 3)) {
            val due = at(17 - level)
            val outlook = forecast(due) { hour("weather_code", 18, code) }.outlook!!
            assertTrue(outlook.alerts(due - 1).isEmpty())
            val alert = outlook.alerts(due).single()
            assertEquals("rain", alert.kind)
            assertEquals(level, alert.severity)
            assertEquals(at(17), alert.start)
            assertEquals(at(18), alert.end)
            assertTrue(alert.text.contains("17 h"))
            if (level == 3) assertEquals("Tormenta 17 h", outlook.rain(due))
            assertTrue(outlook.alerts(at(18)).isEmpty())
        }
        val wind = forecast(at(15)) {
            hour("wind_gusts_10m", 18, 59.9)
            hour("wind_gusts_10m", 19, 60.0)
        }.outlook!!
        assertTrue(wind.alerts(at(15) - 1).isEmpty())
        assertEquals(at(18), wind.alerts(at(15)).single().start)
    }

    @Test fun oneEpisodeCanEscalateWithoutBringingForwardLaterStages() {
        val o = forecast(at(15)) {
            hour("precipitation_probability", 17, 60)
            hour("precipitation", 18, 0.1)
            hour("precipitation", 19, 7.5)
            hour("weather_code", 20, 63)
            hour("weather_code", 21, 97)
            hour("weather_code", 23, 61)
        }.outlook!!
        val stages = (15..17).map { o.alerts(at(it)).single() }
        assertEquals(listOf(1, 2, 3), stages.map { it.severity })
        assertTrue(stages.all { it.kind == "rain" && it.start == at(16) && it.end == at(21) })
        assertTrue(stages.last().text.contains("20 h"))
        assertEquals(at(22), o.alerts(at(21)).single().start)
        assertEquals(2, o.dailyRisks(at(15)).size)
    }

    @Test fun aDryLabelNeedsContinuousCompleteCoverageIncludingTheLastPartialHour() {
        val now = at(14, 30)
        assertEquals("Sin lluvia · 3 h", forecast(now).outlook!!.rain(now))
        for (missing in listOf("weather_code", "time", "precipitation", "precipitation_probability")) {
            val o = forecast(now) { hour(missing, 18, JSONObject.NULL) }.outlook!!
            assertEquals(missing, "", o.rain(now))
        }
        val partial = forecast(now) {
            getJSONObject("hourly").remove("precipitation_probability")
            hour("wind_gusts_10m", 17, 91)
        }.outlook!!
        assertEquals("", partial.rain(now))
        assertEquals("wind", partial.alerts(now).single().kind)
        val snow = forecast(now) {
            hour("weather_code", 16, 73)
            hour("precipitation", 16, 10.0)
        }.outlook!!
        assertTrue(snow.alerts(now).isEmpty())
        assertEquals("Nieve 15 h", snow.rain(now))
    }

    @Test fun eveningForecastComparesOnlyMaximaFromTheSameRequest() {
        val today = at(18)
        val first = forecast(today, place = "Zona A") {
            daily("temperature_2m_min", 2, -1)
            daily("temperature_2m_max", 2, 9)
            hour("temperature_2m", 30, -1.0)
            hour("temperature_2m", 31, 0.0)
        }.outlook!!
        assertTrue(first.alerts(today - 1).isEmpty())
        val alerts = first.alerts(today)
        assertEquals(setOf("frost", "temperature"), alerts.map { it.kind }.toSet())
        val frost = alerts.single { it.kind == "frost" }
        assertEquals(at(30), frost.start)
        assertEquals(at(32), frost.end)
        assertTrue(frost.text.contains("Posible helada"))
        assertTrue(first.dailyRisks(today).isEmpty())
        assertEquals(2, first.dailyRisks(at(29)).size)
        assertEquals("temperature", first.dailyRisks(at(32)).single().kind)

        val second = forecast(today, place = "Zona B") {
            daily("temperature_2m_max", 0, 28)
            daily("temperature_2m_max", 1, 29)
            daily("temperature_2m_max", 2, 30)
        }.outlook!!
        assertTrue(second.alerts(today).isEmpty())
        assertTrue(second.dailyRisks(today).isEmpty())
    }

    @Test fun morningSummaryIncludesPendingWindAndOmitsFinishedRain() {
        val now = at(8)
        val o = forecast(now) {
            daily("weather_code", 1, 65)
            hour("weather_code", 8, 65)
            hour("wind_gusts_10m", 19, 70)
        }.outlook!!
        val pending = o.dailyRisks(now).single()
        assertTrue(o.alerts(now).isEmpty())
        assertEquals("wind", pending.kind)
        val text = o.summary(now)
        assertTrue(text.contains(pending.text))
        assertTrue(text.contains("6°") && text.contains("17°"))
        assertFalse(text.contains("lluvia", ignoreCase = true))
        assertEquals("", forecast(now) { daily("temperature_2m_max", 1, JSONObject.NULL) }.outlook!!.summary(now))
    }

    @Test fun repeatedAutumnHoursAreDistinctInstantsInTheForecastZone() {
        val fall = LocalDate.of(2030, 10, 27)
        val first = at(2, date = fall)
        val second = at(3, date = fall)
        assertEquals(2, Instant.ofEpochMilli(first).atZone(zone).hour)
        assertEquals(2, Instant.ofEpochMilli(second).atZone(zone).hour)
        val data = forecast(first, fall) { hour("weather_code", 4, 61) }
        assertEquals(second, data.outlook!!.alerts(first).single().start)
        val hours = data.outlook.upcomingHours(first)
        assertEquals(listOf(first, second), hours.take(2).map { it.time })
        assertEquals(61, hours[1].code)
        assertEquals("Mañana · Despejado · 7° a 18°", data.tomorrow)
    }

    @Test fun weekAndNext24HoursSurviveTheEncryptedCacheFormat() {
        val now = at(23, 30)
        val data = forecast(now) {
            getJSONObject("current").put("apparent_temperature", 10.6).put("wind_speed_10m", 12.2).put("is_day", 0)
            val daily = getJSONObject("daily")
            for (i in 3..7) {
                daily("time", i, at(0, date = day.plusDays(i - 1L)) / 1000)
                daily("temperature_2m_max", i, 20)
                daily("temperature_2m_min", i, 8)
                daily("weather_code", i, 3)
            }
            daily.put("sunrise", JSONArray(List(8) { at(7, date = day.plusDays(it - 1L)) / 1000 }))
            daily.put("sunset", JSONArray(List(8) { at(20, date = day.plusDays(it - 1L)) / 1000 }))
            daily.put("precipitation_probability_max", JSONArray(listOf(70, 5, 92, 0, 100, -1, 200, null)))
            getJSONObject("hourly").put("time", JSONArray(List(192) { at(it) / 1000 }))
            hour("weather_code", 25, 63)
            hour("precipitation_probability", 25, 92)
            hour("temperature_2m", 24, 9.0)
            hour("temperature_2m", 25, 7.0)
        }
        val restored = LocalWeather.decode(JSONObject(data.encode().toString()), now)
        assertEquals(data, restored)
        assertEquals(11, restored.feelsLike)
        assertEquals(12, restored.wind)
        assertEquals(false, restored.daytime)
        val forecast = restored.outlook!!
        val days = forecast.upcomingDays(now)
        assertEquals((0L..6L).map { day.plusDays(it) }, days.map { it.date })
        assertEquals(listOf(5, 92, 0, 100, null, null, null), days.map { it.probability })
        assertEquals(at(7), days.first().sunrise)
        assertTrue(forecast.isNight(at(6, 59), fallbackDaytime = true))
        assertFalse(forecast.isNight(at(7), fallbackDaytime = false))
        assertFalse(forecast.upcomingHours(at(7), currentDaytime = false).first().night)
        assertTrue(forecast.upcomingHours(at(20), currentDaytime = true).first().night)
        val hours = forecast.upcomingHours(now)
        assertEquals(24, hours.size)
        assertEquals(ForecastHour(at(24), 9, 63, 92, true), hours[1])
        assertEquals(7, hours[2].temperature)
        assertFalse(hours.first { it.time == at(31) }.night)
        assertEquals(at(24), forecast.alerts(now).single().start)
        assertEquals(day.plusDays(1), forecast.upcomingDays(at(24)).first().date)
        assertNull(LocalWeather.decode(data.encode(), now + WEATHER_LIMIT).outlook)
    }

    @Test fun springGapAndUnreportedHoursAreNotInvented() {
        val date = LocalDate.of(2030, 3, 31)
        val now = at(1, 15, date)
        val outlook = forecast(now, date) {
            hour("time", 3, JSONObject.NULL)
            hour("precipitation_probability", 4, JSONObject.NULL)
        }.outlook!!
        val hours = outlook.upcomingHours(now)
        assertEquals(listOf(1, 4, 5), hours.take(3).map { outlook.local(it.time).hour })
        assertNull(hours[1].temperature)
        assertNull(hours[1].probability)
    }

    @Test fun wakeSummaryWaitsForANewForecastAndSurvivesProcessRestart() {
        val now = at(9)
        val fresh = forecast(now) {
            hour("weather_code", 8, 61) // already finished
            hour("wind_gusts_10m", 12, 72)
        }
        val sleeping = briefing(DeliveryState(), Rest.ASLEEP, at(7), zone, fresh)
        assertTrue(sleeping.text.isEmpty())
        val unknown = briefing(sleeping.state, Rest.UNKNOWN, now, zone, fresh)
        assertTrue(unknown.text.isEmpty())
        val stale = briefing(unknown.state, Rest.AWAKE, now, zone,
            fresh.copy(updated = now - WEATHER_LIMIT))
        assertTrue(stale.text.isEmpty())
        val wake = briefing(DeliveryState.decode(stale.state.encode()), Rest.AWAKE, now, zone, fresh)
        assertTrue(wake.morning)
        assertTrue(wake.text.contains("Rachas"))
        assertFalse(wake.text.contains("Lluvia"))
        assertFalse(wake.state.encode().contains("Demo"))
        val seen = DeliveryState.decode(wake.state.encode())
        assertEquals(wake.state, seen)
        val repeat = briefing(seen, Rest.AWAKE, now, zone, fresh.copy(place = "Otro lugar"))
        assertTrue(repeat.text.isEmpty())
        val nap = briefing(seen, Rest.ASLEEP, now, zone, null)
        assertTrue(briefing(nap.state, Rest.AWAKE, now, zone, fresh).text.isEmpty())
    }

    @Test fun alertIsGroupedAndRepeatedOnlyForEscalation() {
        val now = at(16)
        fun data(code: Int) = forecast(now) {
            hour("weather_code", 18, code)
            hour("wind_gusts_10m", 18, 68)
        }
        val initial = DeliveryState()
        val denied = briefing(initial, Rest.AWAKE, now, zone, data(61), canAlert = false)
        assertTrue(denied.text.isBlank())
        val first = briefing(denied.state, Rest.AWAKE, now, zone, data(61))
        assertTrue(first.text.contains("Lluvia") && first.text.contains("Rachas"))
        assertTrue(briefing(first.state, Rest.AWAKE, now, zone, data(61)).text.isEmpty())
        val storm = briefing(first.state, Rest.AWAKE, now, zone, data(97))
        assertTrue(storm.text.contains("Tormenta"))
        assertFalse(storm.text.contains("Rachas"))
        assertTrue(briefing(storm.state, Rest.AWAKE, now, zone, data(65)).text.isEmpty())
        assertTrue(briefing(storm.state, Rest.AWAKE, at(19), zone, null).state.episodes.isEmpty())
    }

    @Test fun quietHoursAreOptionalAndRespectTheMinuteBoundaries() {
        val disabled = QuietHours()
        assertFalse(disabled.enabled)
        assertEquals(Rest.AWAKE, disabled.rest(at(2), zone))
        assertFalse(disabled.crossedEnd(at(2), at(8), zone))
        val night = QuietHours(true, 23 * 60 + 15, 7 * 60 + 5)
        assertEquals(Rest.AWAKE, night.rest(at(23, 14), zone))
        assertEquals(Rest.ASLEEP, night.rest(at(23, 15), zone))
        assertEquals(Rest.ASLEEP, night.rest(at(0), zone))
        assertEquals(Rest.ASLEEP, night.rest(at(7, 4), zone))
        assertEquals(Rest.AWAKE, night.rest(at(7, 5), zone))
        assertEquals(Rest.UNKNOWN, night.copy(end = night.start).rest(at(7), zone))
        assertFalse(night.copy(start = -1).valid)
        assertFalse(night.copy(end = 1440).valid)
    }

    @Test fun resumeAfterMissedNightOrDaytimeRestDoesNotNeedExtraAlarms() {
        val night = QuietHours(enabled = true)
        val evening = at(22, date = day.minusDays(1))
        assertFalse(night.crossedEnd(evening, at(6, 59), zone))
        assertTrue(night.crossedEnd(evening, at(7), zone))
        assertFalse(night.crossedEnd(at(7), at(9), zone))
        assertFalse(night.crossedEnd(0, at(9), zone))
        assertFalse(night.copy(summary = false).crossedEnd(evening, at(7), zone))
        val nap = QuietHours(true, 13 * 60, 14 * 60)
        assertEquals(Rest.ASLEEP, nap.rest(at(13, 30), zone))
        assertEquals(Rest.AWAKE, nap.rest(at(0), zone))
        assertTrue(nap.crossedEnd(at(12), at(15), zone))
        assertFalse(nap.crossedEnd(at(15), at(16), zone))
    }

    @Test fun disablingSummaryStillAllowsAnAlertAfterRest() {
        val now = at(9)
        val fresh = forecast(now) { hour("weather_code", 10, 97) }
        val sleeping = briefing(DeliveryState(), Rest.ASLEEP, at(7), zone, null)
        val wake = briefing(sleeping.state, Rest.AWAKE, now, zone, fresh, canSummarize = false)
        assertFalse(wake.morning)
        assertTrue(wake.text.contains("Tormenta"))
        assertEquals(0L, wake.state.slept)
        assertTrue(briefing(wake.state, Rest.AWAKE, now, zone, fresh).text.isEmpty())
    }
}
