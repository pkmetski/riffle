package com.riffle.feature.reader.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import com.riffle.feature.designsystem.TestTags
import kotlin.test.Test

class ReaderLoadingIndicatorTest {

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun showsSpinnerWithoutPreparationText() = runComposeUiTest {
        setContent { ReaderLoadingIndicator(preparation = null) }
        onNodeWithTag(TestTags.READER_LOADING).assertIsDisplayed()
        onNodeWithTag(TestTags.READER_PREPARING_BOOK).assertDoesNotExist()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun showsPreparationTextWhenProgressReported() = runComposeUiTest {
        setContent { ReaderLoadingIndicator(preparation = 2 to 5) }
        onNodeWithTag(TestTags.READER_LOADING).assertIsDisplayed()
        onNodeWithTag(TestTags.READER_PREPARING_BOOK).assertIsDisplayed()
    }
}
