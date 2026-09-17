package com.example.npucourse.domain.importer

import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.npucourse.data.repository.OfficialClassroomRepository
import com.example.npucourse.domain.classroom.OfficialClassroomParser
import com.example.npucourse.domain.classroom.OfficialClassroomQuery
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class OfficialClassroomRuntimeTest {
    @Test fun campusDeclarationParsesOnAndroidRegexEngine() {
        val campuses = OfficialClassroomParser.campuses("var _campusList = [{text:'长安校区',value:'1'}];")
        assertEquals("长安校区",campuses.single().name)
    }

    @Test fun authorizedSessionQueriesRealCatalogAndFreeRooms() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("runAuthenticatedNwpu") == "true")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val repository = OfficialClassroomRepository(instrumentation.targetContext)
        try {
            val campuses = repository.campuses(); assertTrue(campuses.isNotEmpty())
            val campus = campuses.firstOrNull { it.name.contains("长安") } ?: campuses.first()
            val buildings = repository.buildings(campus.id); assertTrue(buildings.isNotEmpty())
            val units = repository.units(campus.id); assertTrue(units.isNotEmpty())
            val result = repository.query(OfficialClassroomQuery(campus.id, buildings.first().id,
                LocalDate.now().toString(),listOf(units.first().id)))
            assertTrue(result.catalogCount > 0)
            assertTrue(result.freeRooms.size <= result.catalogCount)
            instrumentation.sendStatus(0, Bundle().apply { putString("stream",
                "NWPU_CLASSROOM_ACCEPTANCE campuses=${campuses.size} buildings=${buildings.size} units=${units.size} catalog=${result.catalogCount} free=${result.freeRooms.size}\n") })
        } finally { repository.close() }
    }
}
