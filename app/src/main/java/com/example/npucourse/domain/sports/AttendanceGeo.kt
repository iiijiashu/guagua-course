package com.example.npucourse.domain.sports

import kotlin.math.*

private fun valid(latitude: Double, longitude: Double) =
    latitude in -90.0..90.0 && longitude in -180.0..180.0

data class Wgs84Point(val latitude: Double, val longitude: Double) {
    init { require(valid(latitude, longitude)) }
}

data class Gcj02Point(val latitude: Double, val longitude: Double) {
    init { require(valid(latitude, longitude)) }
    fun longitudeLatitude() = "$longitude,$latitude"
}

object AttendanceGeo {
    private const val AXIS = 6378245.0
    private const val ECCENTRICITY = 0.006693421622965943

    fun toGcj02(point: Wgs84Point): Gcj02Point {
        val lat = point.latitude
        val lon = point.longitude
        if (lon !in 72.004..137.8347 || lat !in 0.8293..55.8271) return Gcj02Point(lat, lon)
        val x = lon - 105
        val y = lat - 35
        val common = (20 * sin(6 * x * PI) + 20 * sin(2 * x * PI)) * 2 / 3
        val latitudeOffset = -100 + 2*x + 3*y + 0.2*y*y + 0.1*x*y + 0.2*sqrt(abs(x)) + common +
            (20*sin(y*PI) + 40*sin(y*PI/3) + 160*sin(y*PI/12) + 320*sin(y*PI/30)) * 2/3
        val longitudeOffset = 300 + x + 2*y + 0.1*x*x + 0.1*x*y + 0.1*sqrt(abs(x)) + common +
            (20*sin(x*PI) + 40*sin(x*PI/3) + 150*sin(x*PI/12) + 300*sin(x*PI/30)) * 2/3
        val radians = Math.toRadians(lat)
        val magic = 1 - ECCENTRICITY * sin(radians).pow(2)
        val curvature = AXIS / sqrt(magic)
        return Gcj02Point(lat + Math.toDegrees(latitudeOffset / (curvature * (1-ECCENTRICITY) / magic)),
            lon + Math.toDegrees(longitudeOffset / (curvature * cos(radians))))
    }

    fun distanceMeters(a: Gcj02Point, b: Gcj02Point): Double {
        val dLat = Math.toRadians(b.latitude - a.latitude)
        val dLon = Math.toRadians(b.longitude - a.longitude)
        val h = sin(dLat/2).pow(2) + cos(Math.toRadians(a.latitude)) *
            cos(Math.toRadians(b.latitude)) * sin(dLon/2).pow(2)
        return 2 * 6371000 * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    fun accuracyLevel(meters: Double) = when {
        !meters.isFinite() || meters < 0 -> -1
        meters < 20 -> 1
        meters < 35 -> 0
        else -> -1
    }

    fun withinRadius(distance: Double, radius: Double) =
        radius.isFinite() && radius > 0 && distance in 0.0..radius
}
