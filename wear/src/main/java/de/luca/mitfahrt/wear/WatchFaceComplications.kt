package de.luca.mitfahrt.wear

import android.app.PendingIntent
import android.content.Intent
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.NoDataComplicationData
import androidx.wear.watchface.complications.data.PhotoImageComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.CountDownTimeReference
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.data.TimeDifferenceComplicationText
import androidx.wear.watchface.complications.data.TimeDifferenceStyle
import androidx.wear.watchface.complications.data.TimeRange
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceService
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import de.luca.mitfahrt.shared.WatchFaceMapSnapshot
import de.luca.mitfahrt.shared.WatchRide
import de.luca.mitfahrt.shared.transit.ResolvedTimeState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.ceil

/** Formatted transit text for the lower watch face slot (next stop, countdown, arrival ETA). */
data class WatchFaceTransitCopy(
    val primaryText: String,
    val secondaryTitle: String,
    val shortText: String,
    val shortTitle: String,
    val description: String,
    val active: Boolean,
    /** Live target instant while a fresh countdown is allowed; null for schedule/stale/paused text. */
    val liveTargetAt: Instant? = null,
    /** Wear OS expiry for this snapshot; null when no time-bounded validity applies. */
    val validUntil: Instant? = null
)

/** Pure JVM formatter for the Mitfahrt Live Watch Face transit details complication. */
object WatchFaceTransitFormat {
    private val clockFormatter = DateTimeFormatter.ofPattern("HH:mm")

    fun format(
        res: Resources,
        map: WatchFaceMapSnapshot?,
        ride: WatchRide?,
        now: Instant,
        zone: ZoneId = ZoneId.of("Europe/Berlin")
    ): WatchFaceTransitCopy {
        fun clock(at: Instant) = at.atZone(zone).format(clockFormatter)
        val activeRide = ride?.takeIf { it.active }
        val state = activeRide?.let { WatchFreshness.state(it, now) }
        val activeMap = map?.forRide(ride)?.takeUnless { it.stale(now) || it.sentAt.plusSeconds(180) <= now }
        if (state == WatchDataState.EXPIRED || activeMap == null && activeRide == null) {
            return WatchFaceTransitCopy(
                primaryText = res.getString(if (state == WatchDataState.EXPIRED) R.string.source_expired else R.string.map_no_ride),
                secondaryTitle = res.getString(R.string.tile_open),
                shortText = res.getString(R.string.face_none),
                shortTitle = res.getString(R.string.map_trip),
                description = res.getString(if (state == WatchDataState.EXPIRED) R.string.face_no_time else R.string.face_inactive),
                active = false
            )
        }

        val line = (activeRide?.line ?: activeMap?.line).orEmpty().ifBlank { res.getString(R.string.map_bus) }
        val destination = (activeRide?.destination ?: activeMap?.destination).orEmpty()
        val nextStop = (activeRide?.nextStop ?: activeMap?.nextStop).orEmpty()
            .ifBlank { destination.ifBlank { res.getString(R.string.next_stop) } }
        val boarded = activeRide?.boarded ?: activeMap?.boarded ?: false
        val stops = activeMap?.remainingStops ?: 0
        val valid = validUntil(activeMap, ride, now)
        if (activeRide?.cancelled == true) {
            return WatchFaceTransitCopy(res.getString(R.string.face_cancelled, line, nextStop), line.take(7),
                res.getString(R.string.status_cancelled), line.take(7),
                res.getString(R.string.face_cancel_detail, line, nextStop), true, validUntil = valid)
        }
        val estimate = activeRide?.usablePositionEstimate(now)
        val resolved = activeRide?.resolvedTimeState()
        val live = activeRide == null || state == WatchDataState.LIVE &&
            activeRide.freshnessAnchor().plusSeconds(120) > now &&
            (resolved == null || resolved == ResolvedTimeState.LIVE || resolved == ResolvedTimeState.DEMO)
        val arrival = when {
            live -> activeRide?.terminalAt ?: activeMap?.arrivalAt
            activeRide?.plannedTerminalAt != null -> activeRide.plannedTerminalAt
            // Legacy boarded snapshots only exposed a terminal clock.
            activeRide?.hasV2Metadata() == false && activeRide.boarded && activeRide.fetchedAt == null -> activeRide.terminalAt
            else -> null
        }
        val arrivalClock = arrival?.let(::clock)
        val secondary = buildList {
            if (boarded || !live) add(line)
            if (arrivalClock != null) add(res.getString(R.string.face_arrival, arrivalClock))
            if (destination.isNotBlank() && (arrivalClock == null || !boarded && live)) add(destination)
            if (boarded || !live) {
                if (stops > 0) add(res.counted(R.plurals.face_stops, stops))
            }
        }.joinToString(" · ").ifBlank { res.getString(R.string.face_tracking) }
        if (!live && estimate == null) {
            val note = res.getString(when {
                activeRide?.running == false -> R.string.face_paused
                state == WatchDataState.LIVE && resolved == ResolvedTimeState.SCHEDULE_ONLY -> R.string.face_no_live
                else -> R.string.data_old
            })
            val plan = activeRide?.plannedTargetAt()?.let(::clock)
            val summary = if (boarded) nextStop else "$line · $nextStop"
            val primary = if (plan == null) summary else summary + " · " + res.getString(R.string.face_schedule, plan) + " · " + note
            return WatchFaceTransitCopy(primary, secondary, plan ?: line.take(7), line.take(7),
                if (plan != null) primary else "$primary, $note", true, validUntil = valid)
        }
        // A position estimate is a fixed observation, never a self-decrementing countdown.
        val nextAt = when {
            estimate != null -> null
            activeRide == null || boarded -> activeMap?.nextStopAt
            else -> activeRide.boardingAt
        }
        val minutes = estimate?.minutes?.toInt() ?: nextAt?.let { minutesUntil(it, now) }
        val duration = when {
            minutes == null -> null
            minutes <= 0 -> res.getString(R.string.face_due)
            else -> res.counted(R.plurals.face_in_minutes, minutes)
        }
        val primary = when {
            boarded -> listOfNotNull(nextStop, duration).joinToString(" · ")
            else -> listOfNotNull(line, duration).joinToString(" ") + " · " + nextStop
        }
        val short = when {
            minutes == null -> arrivalClock ?: line.take(7)
            minutes <= 0 -> res.getString(R.string.face_due)
            else -> res.counted(R.plurals.trip_minutes, minutes)
        }
        val description = if (boarded) res.getString(R.string.face_line_next, line, primary, secondary) else "$primary, $secondary"
        val basis = estimate?.let {
            ", " + res.getString(if (it.basis == "bus") R.string.trip_bus_estimate else R.string.trip_gps_estimate)
        }.orEmpty()
        return WatchFaceTransitCopy(primary, secondary, short, line.take(7), description + basis,
            true, liveTargetAt = nextAt, validUntil = valid)
    }

    internal fun minutesUntil(target: Instant, now: Instant): Int =
        ceil((target.epochSecond - now.epochSecond) / 60.0).toInt().coerceAtLeast(0)

    /** Expiry handed to Wear OS so stale snapshots disappear instead of freezing as live. */
    internal fun validUntil(map: WatchFaceMapSnapshot?, ride: WatchRide?, now: Instant): Instant? {
        val current = ride?.takeIf { it.active }
        val frame = map?.forRide(ride)?.takeUnless { it.stale(now) }
        if (current == null) return frame?.sentAt?.plusSeconds(180)?.takeIf { it > now }
        if (WatchFreshness.state(current, now) == WatchDataState.EXPIRED) return null
        val limit = WatchFreshness.usableUntil(current)
        if (current.cancelled) return limit
        val estimate = current.usablePositionEstimate(now)
        return listOfNotNull(
            limit,
            estimate?.expiresAt,
            frame?.sentAt?.plusSeconds(180)?.takeIf { it > now },
            current.freshnessAnchor().plusSeconds(120).takeIf { !current.stale(now) && it > now }
        ).minOrNull()
    }
}

/** The live route map (or the route diagram fallback) as a PHOTO_IMAGE for the full-face slot of Mitfahrt Live. */
class RideMapComplicationService : ComplicationDataSourceService() {
    override fun onComplicationRequest(request: ComplicationRequest, listener: ComplicationRequestListener) {
        if (request.complicationType != ComplicationType.PHOTO_IMAGE) {
            listener.onComplicationData(NoDataComplicationData())
            return
        }
        val store = (application as WatchApplication).store
        val library = store.library.value
        val ride = selectActiveWatchRide(store.ride.value, library)
        val map = store.watchFaceMap.value?.forRide(ride)
        val mapIntent = Intent(this, WatchActivity::class.java).apply {
            putExtra(WatchActivity.EXTRA_VIEW, WatchActivity.VIEW_MAP)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val tap = PendingIntent.getActivity(
            this,
            101,
            mapIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val now = Instant.now()
        val bitmap = WatchFaceFallbackMapRenderer.rideImage(watchResources(library), map, ride, now)
        if (bitmap == null) {
            listener.onComplicationData(NoDataComplicationData())
            RideTileUpdates.requestPhone(this)
            return
        }

        val validUntil = WatchFaceTransitFormat.validUntil(map, ride, now)
        val data = PhotoImageComplicationData.Builder(
            Icon.createWithBitmap(bitmap),
            PlainComplicationText.Builder(getString(R.string.preview_bus_map)).build()
        ).setTapAction(tap)
            .apply { if (validUntil != null) setValidTimeRange(TimeRange.between(now, validUntil)) }.build()

        listener.onComplicationData(data)
        RideTileUpdates.requestPhone(this)
    }

    override fun getPreviewData(type: ComplicationType): ComplicationData {
        if (type != ComplicationType.PHOTO_IMAGE) return NoDataComplicationData()
        val bitmap = WatchFaceFallbackMapRenderer.renderPreview(resources, getString(R.string.preview_line), getString(R.string.preview_destination))
        return PhotoImageComplicationData.Builder(
            Icon.createWithBitmap(bitmap),
            PlainComplicationText.Builder(getString(R.string.preview_bus_map)).build()
        ).build()
    }
}

/**
 * Provides next stop, time to next stop, and arrival ETA for the lower transit bar of the
 * Mitfahrt Live Watch Face (and any other Wear OS watch face supporting LONG_TEXT / SHORT_TEXT).
 */
class RideDetailComplicationService : ComplicationDataSourceService() {
    override fun onComplicationRequest(request: ComplicationRequest, listener: ComplicationRequestListener) {
        val store = (application as WatchApplication).store
        val library = store.library.value
        val ride = selectActiveWatchRide(store.ride.value, library)
        val map = store.watchFaceMap.value?.forRide(ride)
        val now = Instant.now()
        val copy = WatchFaceTransitFormat.format(watchResources(library), map, ride, now)
        val tap = PendingIntent.getActivity(
            this,
            102,
            Intent(this, WatchActivity::class.java).apply {
                putExtra(WatchActivity.EXTRA_VIEW, WatchActivity.VIEW_ACTIVE)
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val liveTarget = copy.liveTargetAt?.takeIf { it.isAfter(now) }
        val countdown = liveTarget?.let {
            TimeDifferenceComplicationText.Builder(TimeDifferenceStyle.SHORT_SINGLE_UNIT, CountDownTimeReference(it)).build()
        }
        val valid = copy.validUntil?.takeIf { it.isAfter(now) }
        val data: ComplicationData = when (request.complicationType) {
            ComplicationType.LONG_TEXT -> LongTextComplicationData.Builder(
                countdown ?: PlainComplicationText.Builder(copy.primaryText).build(),
                PlainComplicationText.Builder(copy.description).build()
            )
                .setTitle(PlainComplicationText.Builder(copy.secondaryTitle).build())
                .setTapAction(tap)
                .apply { if (valid != null) setValidTimeRange(TimeRange.between(now, valid)) }.build()

            ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(
                countdown ?: PlainComplicationText.Builder(copy.shortText).build(),
                PlainComplicationText.Builder(copy.description).build()
            )
                .setTitle(PlainComplicationText.Builder(copy.shortTitle).build())
                .setTapAction(tap)
                .apply { if (valid != null) setValidTimeRange(TimeRange.between(now, valid)) }.build()

            else -> NoDataComplicationData()
        }
        listener.onComplicationData(data)
        RideTileUpdates.requestPhone(this)
    }

    override fun getPreviewData(type: ComplicationType): ComplicationData = when (type) {
        ComplicationType.LONG_TEXT -> LongTextComplicationData.Builder(
            PlainComplicationText.Builder(getString(R.string.next_stop)).build(),
            PlainComplicationText.Builder(getString(R.string.preview_next)).build()
        )
            .setTitle(PlainComplicationText.Builder(getString(R.string.preview_arrival)).build())
            .build()

        ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(
            PlainComplicationText.Builder(getString(R.string.preview_line)).build(),
            PlainComplicationText.Builder(getString(R.string.preview_next)).build()
        )
            .setTitle(PlainComplicationText.Builder(getString(R.string.preview_line)).build())
            .build()

        else -> NoDataComplicationData()
    }
}

/**
 * Full-face 450x450 picture for an active ride whose phone has not sent a map tile (demo ride, or a line
 * without verified geometry). It is a route diagram, not a map: no streets are drawn because none are known,
 * and stop ticks and the bus marker appear only when the phone reported stop count and progress.
 * Everything sits in the open band between the clock (to y 148) and the transit slot (from y 284).
 */
internal object WatchFaceFallbackMapRenderer {
    private const val SIZE = 450
    private const val LEFT = 48f
    private const val RIGHT = SIZE - 48f
    private const val TRACK_Y = 222f
    /** More ticks than this blur into a dashed line on a 450 px face, so they are left out. */
    private const val MAX_STOP_TICKS = 12

    // Mitfahrt dark palette: Beere only for the line sign and the travelled part, neutrals for the rest.
    private val berry = Color.rgb(255, 155, 199)
    private val onBerry = Color.rgb(24, 19, 29)
    private val ink = Color.rgb(248, 242, 248)
    private val soft = Color.rgb(203, 192, 206)
    /** About 3:1 against black, so the remaining route stays visible as a graphic. */
    private val track = Color.rgb(102, 92, 108)

    /** The phone's map tile when one arrived, otherwise the route diagram; null without an active ride. */
    fun rideImage(res: Resources, map: WatchFaceMapSnapshot?, ride: WatchRide?, now: Instant = Instant.now()): Bitmap? {
        val frame = map?.forRide(ride)?.takeUnless { it.stale(now) || it.sentAt.plusSeconds(180) <= now }
        if (frame == null && ride?.active != true) return null
        if (ride?.cancelled == true) return null
        val stale = ride?.takeIf { it.active }?.stale(now) == true || map?.takeIf { it.active }?.stale(now) == true
        val expired = ride?.takeIf { it.active }?.let { WatchFreshness.state(it, now) == WatchDataState.EXPIRED } == true
        if (expired) return null
        return frame?.takeIf { !stale && it.mapPng.isNotEmpty() }?.let { snapshot ->
            runCatching { BitmapFactory.decodeByteArray(snapshot.mapPng, 0, snapshot.mapPng.size) }.getOrNull()
        } ?: renderActive(res, frame, ride, stale)
    }

    fun renderPreview(res: Resources, line: String, destination: String): Bitmap = render(res, line = line, destination = destination, boarded = true,
        progress = 0.54f, totalStops = 8, remainingStops = 4)

    private fun renderActive(res: Resources, map: WatchFaceMapSnapshot?, ride: WatchRide?, stale: Boolean = false): Bitmap {
        val activeMap = map?.takeIf { it.active }
        val boarded = activeMap?.boarded ?: ride?.boarded ?: false
        return render(
            res,
            line = (activeMap?.line?.ifBlank { null } ?: ride?.line).orEmpty().ifBlank { "Bus" },
            destination = (activeMap?.destination?.ifBlank { null } ?: ride?.destination).orEmpty(),
            boarded = boarded,
            // Without a phone snapshot the position is unknown; before boarding the bus is still at the start.
            // A stale/paused position is never drawn as a live bus marker.
            progress = if (stale) null else activeMap?.let { it.progressPercent / 100f } ?: if (!boarded) 0f else null,
            totalStops = activeMap?.totalStops ?: 0,
            remainingStops = activeMap?.remainingStops ?: 0,
            staleLabel = when {
                ride?.running == false -> res.getString(R.string.trip_paused)
                stale -> res.getString(R.string.data_old)
                else -> null
            }
        )
    }

    private fun render(res: Resources, line: String, destination: String, boarded: Boolean, progress: Float?,
        totalStops: Int, remainingStops: Int, staleLabel: String? = null): Bitmap {
        val bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.BLACK)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        // Line sign as on the bus display: filled Beere, tight 12 px (6 dp) corners, dark number.
        paint.textSize = 22f
        paint.isFakeBoldText = true
        val label = line.take(6)
        val signRight = LEFT + maxOf(56f, paint.measureText(label) + 24f)
        paint.color = berry
        canvas.drawRoundRect(RectF(LEFT, 160f, signRight, 194f), 12f, 12f, paint)
        paint.color = onBerry
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText(label, (LEFT + signRight) / 2f, 185f, paint)

        if (destination.isNotBlank()) {
            paint.color = ink
            paint.textSize = 20f
            paint.textAlign = Paint.Align.LEFT
            canvas.drawText(fit(paint, destination, RIGHT - signRight - 14f), signRight + 14f, 184f, paint)
        }

        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = 6f
        paint.color = track
        canvas.drawLine(LEFT, TRACK_Y, RIGHT, TRACK_Y, paint)
        val busX = progress?.let { LEFT + (RIGHT - LEFT) * it.coerceIn(0f, 1f) }
        if (busX != null && busX > LEFT) {
            paint.color = berry
            canvas.drawLine(LEFT, TRACK_Y, busX, TRACK_Y, paint)
        }

        paint.style = Paint.Style.FILL
        if (totalStops in 3..MAX_STOP_TICKS) for (i in 1 until totalStops - 1) {
            val x = LEFT + (RIGHT - LEFT) * i / (totalStops - 1)
            paint.color = Color.BLACK
            canvas.drawCircle(x, TRACK_Y, 6f, paint)
            paint.color = if (busX != null && x <= busX) berry else soft
            canvas.drawCircle(x, TRACK_Y, 3.5f, paint)
        }

        // Start as an open ring, exit as a filled dot.
        paint.color = Color.BLACK
        canvas.drawCircle(LEFT, TRACK_Y, 8f, paint)
        canvas.drawCircle(RIGHT, TRACK_Y, 8f, paint)
        paint.color = ink
        canvas.drawCircle(RIGHT, TRACK_Y, 5.5f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.5f
        canvas.drawCircle(LEFT, TRACK_Y, 5f, paint)

        if (busX != null) {
            paint.style = Paint.Style.FILL
            paint.color = Color.BLACK
            canvas.drawCircle(busX, TRACK_Y, 13f, paint)
            paint.color = berry
            canvas.drawCircle(busX, TRACK_Y, 10f, paint)
        }

        paint.style = Paint.Style.FILL
        paint.isFakeBoldText = false
        paint.textSize = 17f
        paint.color = soft
        paint.textAlign = Paint.Align.LEFT
        canvas.drawText(staleLabel ?: when {
            !boarded -> res.getString(R.string.map_boarding)
            remainingStops > 0 -> res.counted(R.plurals.map_remaining, remainingStops)
            else -> res.getString(R.string.map_on_route)
        }, LEFT, 262f, paint)
        // Says plainly that this is a diagram, so nobody reads the straight line as a street.
        paint.textAlign = Paint.Align.RIGHT
        canvas.drawText(res.getString(R.string.map_no_base), RIGHT, 262f, paint)
        return bitmap
    }

    private fun fit(paint: Paint, text: String, width: Float): String {
        if (paint.measureText(text) <= width) return text
        val count = paint.breakText(text, true, width - paint.measureText("…"), null)
        return text.take(count).trimEnd() + "…"
    }
}
