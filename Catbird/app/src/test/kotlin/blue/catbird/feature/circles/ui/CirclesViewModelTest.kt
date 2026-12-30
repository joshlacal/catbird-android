package blue.catbird.feature.circles.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import blue.catbird.data.auth.AuthRepository
import blue.catbird.data.auth.AuthState
import blue.catbird.feature.circles.data.CircleAccessRequiredException
import blue.catbird.feature.circles.data.CircleAvailability
import blue.catbird.feature.circles.data.CircleInfo
import blue.catbird.feature.circles.data.CirclePage
import blue.catbird.feature.circles.data.CircleReadRepository
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CirclesViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val owner = MutableStateFlow<AuthState>(AuthState.Authenticated("did:example:one"))
    private val repository = mockk<CircleReadRepository>()
    private val auth = mockk<AuthRepository>()
    private val first = CircleInfo("space-one", "Field notes", true)
    private lateinit var model: CirclesViewModel

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
        every { auth.authState } returns owner
        coEvery { repository.capabilities(any()) } returns CircleAvailability.Available
        coEvery { repository.list("did:example:one", null) } returns CirclePage(listOf(first), "cursor-one")
        model = CirclesViewModel(repository, auth, SavedStateHandle())
    }

    @After fun tearDown() {
        model.viewModelScope.cancel()
        Dispatchers.resetMain()
    }

    @Test fun paginationNeverUsesThePreviousAccountsCursor() =
        runTest(dispatcher) {
            runCurrent()
            val second = CircleInfo("space-two", "New account", true)
            coEvery { repository.list("did:example:two", null) } returns CirclePage(listOf(second), null)
            owner.value = AuthState.Authenticated("did:example:two")
            model.nextPage()
            runCurrent()
            coVerify(exactly = 0) { repository.list("did:example:two", "cursor-one") }
            assertEquals(listOf(second), model.state.value.circles)
        }

    @Test fun losingAccessDropsPreviouslyVisibleContent() =
        runTest(dispatcher) {
            runCurrent()
            coEvery { repository.list("did:example:one", "cursor-one") } throws CircleAccessRequiredException()
            model.nextPage()
            runCurrent()
            assertEquals(CircleAvailability.AccessRequired, model.state.value.availability)
            assertEquals(emptyList<CircleInfo>(), model.state.value.circles)
            assertNull(model.state.value.nextCursor)
        }

    @Test fun repeatedCursorStopsAfterDeduplicatingThePage() =
        runTest(dispatcher) {
            runCurrent()
            coEvery { repository.list("did:example:one", "cursor-one") } returns CirclePage(listOf(first), "cursor-one")
            model.nextPage()
            runCurrent()
            assertEquals(listOf(first), model.state.value.circles)
            assertNull(model.state.value.nextCursor)
        }

    @Test fun refreshInvalidatesVolatilePublicCaches() =
        runTest(dispatcher) {
            every { repository.invalidateCapabilities(any()) } just Runs
            runCurrent()
            model.refresh()
            runCurrent()
            verify(atLeast = 1) { repository.invalidateCapabilities(null) }
        }
}
