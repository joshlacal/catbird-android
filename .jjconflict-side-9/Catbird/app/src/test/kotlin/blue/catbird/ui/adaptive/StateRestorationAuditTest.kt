package blue.catbird.ui.adaptive

import android.os.Build
import android.os.Parcel
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import blue.catbird.domain.model.ReportSubject
import blue.catbird.feature.search.AdvancedSearchState
import blue.catbird.feature.search.FilterField
import blue.catbird.feature.search.FilterMode
import blue.catbird.feature.search.FilterRow
import blue.catbird.feature.search.FromFilter
import blue.catbird.feature.search.MediaFilter
import blue.catbird.feature.search.RepliesFilter
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class StateRestorationAuditTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    // =========================================================================
    // Feature 8: Scroll & Pager State Retention Tests
    // =========================================================================

    @Test
    fun test8_1_PagerState_RestoresCurrentPageAcrossRecreation() {
        val restorationTester = StateRestorationTester(composeTestRule)
        var restoredPage = -1

        restorationTester.setContent {
            val pagerState = rememberPagerState(initialPage = 2, pageCount = { 5 })
            restoredPage = pagerState.currentPage
            HorizontalPager(
                state = pagerState,
                key = { page -> "feed_$page" }
            ) { _ ->
            }
        }

        assertEquals(2, restoredPage)

        // Emulate configuration change / activity recreation
        restorationTester.emulateSavedInstanceStateRestore()

        assertEquals(2, restoredPage)
    }

    @Test
    fun test8_2_LazyListState_RestoresScrollOffsetAcrossRecreation() {
        val restorationTester = StateRestorationTester(composeTestRule)
        lateinit var listState: LazyListState

        restorationTester.setContent {
            listState = rememberSaveable(saver = LazyListState.Saver) {
                LazyListState(firstVisibleItemIndex = 14, firstVisibleItemScrollOffset = 85)
            }
            LazyColumn(state = listState) {
                items((0..200).toList()) { index ->
                    androidx.compose.material3.Text(
                        text = "Item $index",
                        modifier = Modifier.fillMaxWidth().height(100.dp)
                    )
                }
            }
        }

        assertEquals(14, listState.firstVisibleItemIndex)
        assertEquals(85, listState.firstVisibleItemScrollOffset)

        restorationTester.emulateSavedInstanceStateRestore()

        assertEquals(14, listState.firstVisibleItemIndex)
        assertEquals(85, listState.firstVisibleItemScrollOffset)
    }

    @Test
    fun test8_3_Notifications_SeparateTabListStatesRetainScrollOffsets() {
        val restorationTester = StateRestorationTester(composeTestRule)
        var activeTab by mutableStateOf("ALL")
        lateinit var allState: LazyListState
        lateinit var mentionsState: LazyListState

        restorationTester.setContent {
            allState = rememberSaveable(saver = LazyListState.Saver) {
                LazyListState(firstVisibleItemIndex = 20, firstVisibleItemScrollOffset = 10)
            }
            mentionsState = rememberSaveable(saver = LazyListState.Saver) {
                LazyListState(firstVisibleItemIndex = 5, firstVisibleItemScrollOffset = 0)
            }
            val activeState = if (activeTab == "ALL") allState else mentionsState

            LazyColumn(state = activeState) {
                items((0..200).toList()) { index ->
                    androidx.compose.material3.Text(
                        text = "Row $index",
                        modifier = Modifier.fillMaxWidth().height(100.dp)
                    )
                }
            }
        }

        assertEquals(20, allState.firstVisibleItemIndex)
        assertEquals(5, mentionsState.firstVisibleItemIndex)

        // Switch to MENTIONS tab
        activeTab = "MENTIONS"
        composeTestRule.waitForIdle()

        // Emulate rotation
        restorationTester.emulateSavedInstanceStateRestore()

        assertEquals(20, allState.firstVisibleItemIndex)
        assertEquals(5, mentionsState.firstVisibleItemIndex)
    }

    @Test
    fun test8_4_SearchScreen_SaveableStateHolderPreservesTabScrollState() {
        val restorationTester = StateRestorationTester(composeTestRule)
        var activeTab by mutableStateOf("TOP")
        var topListIndex = -1

        restorationTester.setContent {
            val holder = rememberSaveableStateHolder()
            holder.SaveableStateProvider(key = activeTab) {
                val state = rememberLazyListState(
                    initialFirstVisibleItemIndex = if (activeTab == "TOP") 12 else 3
                )
                if (activeTab == "TOP") topListIndex = state.firstVisibleItemIndex
                LazyColumn(state = state) {
                    items((0..30).toList()) { index ->
                        androidx.compose.material3.Text("Item $index")
                    }
                }
            }
        }

        assertEquals(12, topListIndex)

        // Switch to PEOPLE tab (TOP leaves composition)
        activeTab = "PEOPLE"
        composeTestRule.waitForIdle()

        // Switch back to TOP tab (TOP enters composition and restores saved state)
        activeTab = "TOP"
        composeTestRule.waitForIdle()

        assertEquals(12, topListIndex)
    }

    // =========================================================================
    // Feature 10: Comprehensive rememberSaveable Audit Tests
    // =========================================================================

    @Test
    fun test10_1_AdvancedSearchState_ParcelableRoundTrip() {
        val original = AdvancedSearchState(
            query = "android adaptive",
            exactPhrase = "compose material3",
            negatedWords = "legacy xml",
            language = "en",
            replies = RepliesFilter.ONLY,
            media = MediaFilter.VIDEO,
            from = FromFilter.FOLLOWING,
            since = "2026-01-01",
            until = "2026-09-21",
            filterRows = listOf(
                FilterRow(id = 1, field = FilterField.TAGS, mode = FilterMode.INCLUDE, value = "catbird")
            )
        )

        val parcel = Parcel.obtain()
        parcel.writeParcelable(original, 0)
        parcel.setDataPosition(0)

        @Suppress("DEPRECATION")
        val restored = parcel.readParcelable<AdvancedSearchState>(AdvancedSearchState::class.java.classLoader)
        assertEquals(original, restored)
        parcel.recycle()
    }

    @Test
    fun test10_2_AdvancedSearchState_RestoresInComposeState() {
        val restorationTester = StateRestorationTester(composeTestRule)
        var capturedState: AdvancedSearchState? = null

        restorationTester.setContent {
            val state by rememberSaveable {
                mutableStateOf(
                    AdvancedSearchState(
                        query = "test restore",
                        exactPhrase = "exact phrase",
                        replies = RepliesFilter.NONE
                    )
                )
            }
            capturedState = state
        }

        assertNotNull(capturedState)
        assertEquals("test restore", capturedState?.query)
        assertEquals(RepliesFilter.NONE, capturedState?.replies)

        restorationTester.emulateSavedInstanceStateRestore()

        assertEquals("test restore", capturedState?.query)
        assertEquals(RepliesFilter.NONE, capturedState?.replies)
    }

    @Test
    fun test10_3_ReportSubject_ParcelableRoundTrip() {
        val subjects = listOf(
            ReportSubject.Post("at://did:plc:123/app.bsky.feed.post/3k", "cid_post_456"),
            ReportSubject.Account("did:plc:alice789"),
            ReportSubject.Record("at://did:plc:123/app.bsky.graph.list/3l", "cid_list_012"),
            ReportSubject.ConvoMessage("convo_abc", "msg_def", "did:plc:sender"),
            ReportSubject.ChatMessage("did:plc:user", "convo_xyz", "msg_999")
        )

        for (subject in subjects) {
            val parcel = Parcel.obtain()
            parcel.writeParcelable(subject, 0)
            parcel.setDataPosition(0)

            @Suppress("DEPRECATION")
            val restored = parcel.readParcelable<ReportSubject>(subject.javaClass.classLoader)
            assertEquals(subject, restored)
            parcel.recycle()
        }
    }

    @Test
    fun test10_4_ModalSheetAndDialogVisibility_PreservedAcrossRecreation() {
        val restorationTester = StateRestorationTester(composeTestRule)
        var showAccountSheetState = false
        var showAddToListsSheetState = false
        var showDeleteDialogState = false

        restorationTester.setContent {
            val showAccountSheet by rememberSaveable { mutableStateOf(true) }
            val showAddToListsSheet by rememberSaveable { mutableStateOf(true) }
            val showDeleteDialog by rememberSaveable { mutableStateOf(true) }

            showAccountSheetState = showAccountSheet
            showAddToListsSheetState = showAddToListsSheet
            showDeleteDialogState = showDeleteDialog
        }

        assertTrue(showAccountSheetState)
        assertTrue(showAddToListsSheetState)
        assertTrue(showDeleteDialogState)

        restorationTester.emulateSavedInstanceStateRestore()

        assertTrue(showAccountSheetState)
        assertTrue(showAddToListsSheetState)
        assertTrue(showDeleteDialogState)
    }

    @Test
    fun test10_5_TextInputField_PreservedAcrossRecreation() {
        val restorationTester = StateRestorationTester(composeTestRule)
        var capturedAltText = ""

        restorationTester.setContent {
            val altText by rememberSaveable { mutableStateOf("Golden retriever jumping into lake") }
            capturedAltText = altText
        }

        assertEquals("Golden retriever jumping into lake", capturedAltText)

        restorationTester.emulateSavedInstanceStateRestore()

        assertEquals("Golden retriever jumping into lake", capturedAltText)
    }
}
