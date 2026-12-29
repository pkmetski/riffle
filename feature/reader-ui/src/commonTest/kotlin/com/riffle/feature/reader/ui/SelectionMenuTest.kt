package com.riffle.feature.reader.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class SelectionMenuTest {

    @Test
    fun allCapabilitiesPresentGivesCanonicalAndroidOrder() {
        val actions = selectionMenuActions(
            annotationsAvailable = true,
            readaloudAvailable = true,
            lookupAvailable = true,
        )
        assertEquals(
            listOf(
                SelectionMenuAction.Copy,
                SelectionMenuAction.Annotate,
                SelectionMenuAction.PlayFromHere,
                SelectionMenuAction.Search,
                SelectionMenuAction.Share,
                SelectionMenuAction.LookUp,
            ),
            actions,
        )
    }

    @Test
    fun noCapabilitiesKeepsOnlyCopySearchShareInOrder() {
        val actions = selectionMenuActions(
            annotationsAvailable = false,
            readaloudAvailable = false,
            lookupAvailable = false,
        )
        assertEquals(
            listOf(SelectionMenuAction.Copy, SelectionMenuAction.Search, SelectionMenuAction.Share),
            actions,
        )
    }

    @Test
    fun annotateAndPlayPrecedeSearchWhenPresent() {
        val actions = selectionMenuActions(
            annotationsAvailable = true,
            readaloudAvailable = true,
            lookupAvailable = false,
        )
        assertEquals(
            listOf(
                SelectionMenuAction.Copy,
                SelectionMenuAction.Annotate,
                SelectionMenuAction.PlayFromHere,
                SelectionMenuAction.Search,
                SelectionMenuAction.Share,
            ),
            actions,
        )
    }

    @Test
    fun lookUpIsLastWhenOnlyLookupPresent() {
        val actions = selectionMenuActions(
            annotationsAvailable = false,
            readaloudAvailable = false,
            lookupAvailable = true,
        )
        assertEquals(
            listOf(SelectionMenuAction.Copy, SelectionMenuAction.Search, SelectionMenuAction.Share, SelectionMenuAction.LookUp),
            actions,
        )
    }
}
