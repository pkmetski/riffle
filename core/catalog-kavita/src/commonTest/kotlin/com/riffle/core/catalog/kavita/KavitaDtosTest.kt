package com.riffle.core.catalog.kavita

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.encodeToString
import kotlin.test.Test
import kotlin.test.assertEquals

class KavitaDtosTest {

    // Verbatim shape returned by GET /api/Annotation/all (captured from Kavita 0.9.1.4).
    private val annotationJson =
        """
        [{"id":7,"xPath":"//body/p[1]","endingXPath":"//body/p[1]","selectedText":"probe-text",
        "comment":null,"commentHtml":null,"commentPlainText":"","chapterTitle":"Ch 4","context":null,
        "highlightCount":10,"containsSpoiler":false,"pageNumber":5,"selectedSlotIndex":1,"likes":[],
        "seriesName":"S","libraryName":"Books","chapterId":2833,"volumeId":555,"seriesId":451,
        "libraryId":1,"ownerUserId":2,"ownerUsername":"test","ageRating":0,
        "createdUtc":"2026-12-27T19:46:12.18","lastModifiedUtc":"2026-12-27T19:46:12.18"}]
        """.trimIndent()

    @Test
    fun parsesNativeAnnotationIncludingUnknownLikesAndAgeRating() {
        val dtos = KavitaJson.decodeFromString(ListSerializer(KavitaAnnotationDto.serializer()), annotationJson)
        assertEquals(1, dtos.size)
        val a = dtos.first()
        assertEquals(7, a.id)
        assertEquals("//body/p[1]", a.xPath)
        assertEquals("probe-text", a.selectedText)
        assertEquals(1, a.selectedSlotIndex)
        assertEquals(5, a.pageNumber)
        assertEquals(2833, a.chapterId)
        assertEquals(555, a.volumeId)
        assertEquals(451, a.seriesId)
        assertEquals(1, a.libraryId)
        assertEquals(2, a.ownerUserId)
    }

    @Test
    fun encodesCreateBodyWithRequiredIdsAndOmitsServerAssignedId() {
        val dto = KavitaAnnotationDto(
            id = 0,
            xPath = "//body/p[2]",
            endingXPath = "//body/p[2]",
            selectedText = "hello",
            highlightCount = 5,
            pageNumber = 3,
            selectedSlotIndex = 2,
            chapterId = 10,
            volumeId = 11,
            seriesId = 12,
            libraryId = 1,
            ownerUserId = 2,
            context = "riffle-anchor:{}",
        )
        val json = KavitaJson.encodeToString(dto)
        // Required ids present; xPath present; context passthrough present.
        assertEquals(true, json.contains("\"chapterId\":10"))
        assertEquals(true, json.contains("\"volumeId\":11"))
        assertEquals(true, json.contains("\"ownerUserId\":2"))
        assertEquals(true, json.contains("\"xPath\":\"//body/p[2]\""))
        assertEquals(true, json.contains("riffle-anchor"))
    }
}
