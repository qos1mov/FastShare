package com.fastshare.app.gesture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HandObservationMapperTest {
    private fun hand(open: Boolean, ts: Long, score: Double = 0.95): HandFrame {
        val points = mutableListOf(
            Landmark(0.50, 0.80),
            Landmark(0.42, 0.72),
            Landmark(0.35, 0.66),
            Landmark(0.30, 0.60),
            Landmark(0.25, 0.55)
        )
        for (x in listOf(0.38, 0.46, 0.54, 0.62)) {
            points += Landmark(x, 0.60)
            points += Landmark(x, 0.50)
            points += Landmark(x, if (open) 0.42 else 0.55)
            points += Landmark(x, if (open) 0.35 else 0.62)
        }
        return HandFrame(points, score, ts)
    }

    private fun assertPoint(ex: Double, ey: Double, p: Pair<Double, Double>) {
        assertEquals(ex, p.first, 1e-9)
        assertEquals(ey, p.second, 1e-9)
    }

    @Test
    fun rotation0() = assertPoint(0.2, 0.3, CoordinateMapper.toDisplay(0.2, 0.3, 0, false))

    @Test
    fun rotation90() = assertPoint(0.7, 0.2, CoordinateMapper.toDisplay(0.2, 0.3, 90, false))

    @Test
    fun rotation180() = assertPoint(0.8, 0.7, CoordinateMapper.toDisplay(0.2, 0.3, 180, false))

    @Test
    fun rotation270() = assertPoint(0.3, 0.8, CoordinateMapper.toDisplay(0.2, 0.3, 270, false))

    @Test
    fun negativeRotationNormalizes() = assertPoint(0.3, 0.8, CoordinateMapper.toDisplay(0.2, 0.3, -90, false))

    @Test
    fun frontCameraMirrorsX() = assertPoint(0.3, 0.2, CoordinateMapper.toDisplay(0.2, 0.3, 90, true))

    @Test(expected = IllegalArgumentException::class)
    fun nonRightAngleRotationIsRejected() {
        CoordinateMapper.toDisplay(0.2, 0.3, 45, false)
    }

    @Test
    fun fistMapsToClosedScoreAndPalmCenter() {
        val obs = HandObservationMapper().map(hand(open = false, ts = 1), 0, false)
        assertTrue(obs.isHandPresent)
        assertTrue("closed ${obs.closedFistScore}", obs.closedFistScore > 0.9f)
        assertTrue(obs.openPalmScore < 0.1f)
        assertEquals(0, obs.fingerCountEstimate)
        assertEquals(0.5f, obs.handCenterX, 1e-6f)
        assertEquals(0.64f, obs.handCenterY, 1e-6f)
        assertNull(obs.nearPhotoId)
    }

    @Test
    fun openHandCountsFourFingers() {
        val obs = HandObservationMapper().map(hand(open = true, ts = 1), 0, false)
        assertEquals(4, obs.fingerCountEstimate)
        assertTrue(obs.openPalmScore > 0.9f)
    }

    @Test
    fun centerIsSmoothed() {
        val m = HandObservationMapper(centerSmoothing = 0.5)
        m.map(hand(open = false, ts = 1), 0, false)
        val mirrored = m.map(hand(open = false, ts = 2), 0, true)
        assertEquals(0.5f, mirrored.handCenterX, 1e-6f)
        m.reset()
        val fresh = m.map(hand(open = false, ts = 3), 90, false)
        assertEquals(0.36f, fresh.handCenterX, 1e-6f)
    }

    @Test
    fun noHandIsNotPresent() {
        val obs = HandObservationMapper().noHand(5)
        assertFalse(obs.isHandPresent)
        assertEquals(5, obs.timestampMs)
    }

    @Test
    fun fistOverPhotoReachesHolding() {
        val sm = GestureStateMachine()
        val m = HandObservationMapper(photoHit = HitTester { _, _ -> "p1" })
        for (ts in 1L..4L) sm.onObservation(m.map(hand(open = false, ts = ts), 0, false))
        assertEquals(GestureState.HOLDING, sm.state)
        assertEquals("p1", sm.heldPhotoId())
    }

    @Test
    fun openHandOverReceiverReleases() {
        var receiver: String? = null
        val sm = GestureStateMachine()
        val m = HandObservationMapper(photoHit = HitTester { _, _ -> "p1" }, receiverHit = HitTester { _, _ -> receiver })
        var ts = 0L
        repeat(4) { sm.onObservation(m.map(hand(open = false, ts = ++ts), 0, false)) }
        receiver = "r1"
        repeat(3) { sm.onObservation(m.map(hand(open = true, ts = ++ts), 0, false)) }
        assertEquals(GestureState.RELEASED, sm.state)
        assertEquals("r1", sm.receiverId())
    }

    @Test
    fun uncertainTrackingOverReceiverNeverReleases() {
        val sm = GestureStateMachine()
        val m = HandObservationMapper(photoHit = HitTester { _, _ -> "p1" }, receiverHit = HitTester { _, _ -> "r1" })
        var ts = 0L
        repeat(4) { sm.onObservation(m.map(hand(open = false, ts = ++ts), 0, false)) }
        assertTrue(sm.state.carriesPhoto)
        repeat(30) {
            ts += 100
            sm.onObservation(m.map(hand(open = true, ts = ts, score = 0.3), 0, false))
            assertTrue(sm.state != GestureState.RELEASED)
        }
        assertEquals(GestureState.CANCELLED, sm.state)
        assertNull(sm.heldPhotoId())
    }

    @Test
    fun poseIsPresentOnlyWithAHand() {
        val m = HandObservationMapper()
        val pose = m.map(hand(open = true, ts = 1), 0, false, leadMs = 30L).pose
        org.junit.Assert.assertNotNull(pose)
        org.junit.Assert.assertNull(m.noHand(5).pose)
    }
}
