package com.example.npucourse

import com.example.npucourse.domain.sports.*
import org.junit.Assert.*
import org.junit.Test

class AttendanceGeoTest {
    @Test fun beijingReferenceAndCoordinateOrder() {
        // Common Tiananmen WGS84 → GCJ-02 reference pair.
        val point = AttendanceGeo.toGcj02(Wgs84Point(39.908823, 116.397470))
        assertEquals(39.910226, point.latitude, 0.000005)
        assertEquals(116.403714, point.longitude, 0.000005)
        assertEquals("108.75,34.03", Gcj02Point(34.03, 108.75).longitudeLatitude())
        assertEquals(Gcj02Point(51.5, -0.12), AttendanceGeo.toGcj02(Wgs84Point(51.5, -0.12)))
    }
    @Test fun distanceAndRadiusBoundary() {
        val a = Gcj02Point(0.0, 0.0)
        assertEquals(111194.93, AttendanceGeo.distanceMeters(a, Gcj02Point(0.0, 1.0)), 0.1)
        assertEquals(0.0, AttendanceGeo.distanceMeters(a, a), 0.0)
        assertTrue(AttendanceGeo.withinRadius(50.0, 50.0))
        assertFalse(AttendanceGeo.withinRadius(50.01, 50.0))
    }
    @Test fun accuracyThresholdsAndMonotonicFreshness() {
        assertEquals(listOf(1, 0, 0, -1, -1), listOf(19.99,20.0,34.99,35.0,Double.NaN).map(AttendanceGeo::accuracyLevel))
        val fix = AttendanceFix(Gcj02Point(34.0,108.0), 5.0, 100)
        assertFalse(fix.fresh(99))
        assertTrue(fix.fresh(15_000_000_100))
        assertFalse(fix.fresh(15_000_000_101))
    }
}
