package blue.catbird.data.repository

import blue.catbird.petrel.client.ATProtoClient
import blue.catbird.petrel.core.types.DID
import blue.catbird.petrel.core.types.Handle
import blue.catbird.petrel.generated.AppBskyActorDefsProfileViewDetailed
import blue.catbird.petrel.generated.AppBskyActorGetProfileParameters
import blue.catbird.petrel.generated.ComAtprotoRepoDeleteRecordInput
import blue.catbird.petrel.generated.ComAtprotoRepoDeleteRecordOutput
import blue.catbird.petrel.generated.deleteRecord
import blue.catbird.petrel.generated.getProfile
import blue.catbird.petrel.network.ATProtoResponse
import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ProfileRepositoryFollowProgressTest {
    private lateinit var atProtoClient: ATProtoClient
    private lateinit var followProgressGuideRepository: FollowProgressGuideRepository
    private lateinit var repository: ProfileRepositoryImpl

    @Before
    fun setUp() {
        mockkStatic("blue.catbird.petrel.generated.AppBskyActorGetProfileKt")
        mockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoDeleteRecordKt")
        atProtoClient = mockk(relaxed = true)
        followProgressGuideRepository = mockk(relaxed = true)
        repository = ProfileRepositoryImpl(atProtoClient, followProgressGuideRepository)
    }

    @After
    fun tearDown() {
        unmockkStatic("blue.catbird.petrel.generated.AppBskyActorGetProfileKt")
        unmockkStatic("blue.catbird.petrel.generated.ComAtprotoRepoDeleteRecordKt")
    }

    @Test
    fun getProfile_syncsFollowCountOnlyForSignedInDid() =
        runTest {
            val myDid = "did:plc:me123"
            coEvery { atProtoClient.networkService.getDid() } returns myDid

            val myProfile =
                AppBskyActorDefsProfileViewDetailed(
                    did = DID.parse(myDid),
                    handle = Handle("me.bsky.social"),
                    followsCount = 24L,
                )
            val actorNamespace = atProtoClient.app.bsky.actor
            coEvery {
                actorNamespace.getProfile(any<AppBskyActorGetProfileParameters>())
            } returns ATProtoResponse(responseCode = 200, data = myProfile)

            val selfResult = repository.getProfile(myDid)
            assertTrue(selfResult.isSuccess)
            verify(exactly = 1) { followProgressGuideRepository.syncFollowCount(myDid, 24) }

            val otherProfile =
                AppBskyActorDefsProfileViewDetailed(
                    did = DID.parse("did:plc:other456"),
                    handle = Handle("other.bsky.social"),
                    followsCount = 2L,
                )
            coEvery {
                actorNamespace.getProfile(any<AppBskyActorGetProfileParameters>())
            } returns ATProtoResponse(responseCode = 200, data = otherProfile)

            val otherResult = repository.getProfile("did:plc:other456")
            assertTrue(otherResult.isSuccess)
            verify(exactly = 0) { followProgressGuideRepository.syncFollowCount("did:plc:other456", any()) }
            verify(exactly = 1) { followProgressGuideRepository.syncFollowCount(myDid, 24) }
        }

    @Test
    fun unfollowUser_recordsUnfollowForSignedInDid() =
        runTest {
            val myDid = "did:plc:me123"
            coEvery { atProtoClient.networkService.getDid() } returns myDid
            val repoNamespace = atProtoClient.com.atproto.repo
            coEvery {
                repoNamespace.deleteRecord(any<ComAtprotoRepoDeleteRecordInput>())
            } returns ATProtoResponse(responseCode = 200, data = ComAtprotoRepoDeleteRecordOutput())

            val result = repository.unfollowUser("at://$myDid/app.bsky.graph.follow/3abc")
            assertTrue(result.isSuccess)
            verify(exactly = 1) { followProgressGuideRepository.recordUnfollow(myDid) }
        }

    @Test
    fun unfollowUser_bindsUpdateToOriginalOwnerWhenActiveAccountSwitchesBeforeResponse() =
        runTest {
            val aliceDid = "did:plc:alice123"
            val bobDid = "did:plc:bob456"
            var activeDid = aliceDid
            coEvery { atProtoClient.networkService.getDid() } answers { activeDid }

            val deferredResponse = CompletableDeferred<ATProtoResponse<ComAtprotoRepoDeleteRecordOutput>>()
            val repoNamespace = atProtoClient.com.atproto.repo
            coEvery {
                repoNamespace.deleteRecord(any<ComAtprotoRepoDeleteRecordInput>())
            } coAnswers { deferredResponse.await() }

            val unfollowJob = async { repository.unfollowUser("at://$aliceDid/app.bsky.graph.follow/3abc") }
            runCurrent()

            activeDid = bobDid
            deferredResponse.complete(ATProtoResponse(responseCode = 200, data = ComAtprotoRepoDeleteRecordOutput()))

            val result = unfollowJob.await()
            assertTrue(result.isSuccess)
            verify(exactly = 1) { followProgressGuideRepository.recordUnfollow(aliceDid) }
            verify(exactly = 0) { followProgressGuideRepository.recordUnfollow(bobDid) }
        }

    @Test
    fun unfollowUser_withHandleUri_bindsUpdateToPreSuspendDidWhenAccountSwitches() =
        runTest {
            val aliceDid = "did:plc:alice123"
            val bobDid = "did:plc:bob456"
            var activeDid = aliceDid
            coEvery { atProtoClient.networkService.getDid() } answers { activeDid }

            val deferredResponse = CompletableDeferred<ATProtoResponse<ComAtprotoRepoDeleteRecordOutput>>()
            val repoNamespace = atProtoClient.com.atproto.repo
            coEvery {
                repoNamespace.deleteRecord(any<ComAtprotoRepoDeleteRecordInput>())
            } coAnswers { deferredResponse.await() }

            val unfollowJob = async { repository.unfollowUser("at://alice.bsky.social/app.bsky.graph.follow/3abc") }
            runCurrent()

            activeDid = bobDid
            deferredResponse.complete(ATProtoResponse(responseCode = 200, data = ComAtprotoRepoDeleteRecordOutput()))

            val result = unfollowJob.await()
            assertTrue(result.isSuccess)
            verify(exactly = 1) { followProgressGuideRepository.recordUnfollow(aliceDid) }
            verify(exactly = 0) { followProgressGuideRepository.recordUnfollow(bobDid) }
        }

    @Test
    fun getProfile_doesNotStoreHydrationWhenReturnedProfileDoesNotMatchRequestedAccount() =
        runTest {
            val aliceDid = "did:plc:alice123"
            val bobDid = "did:plc:bob456"
            var activeDid = aliceDid
            coEvery { atProtoClient.networkService.getDid() } answers { activeDid }

            val deferredResponse = CompletableDeferred<ATProtoResponse<AppBskyActorDefsProfileViewDetailed>>()
            val actorNamespace = atProtoClient.app.bsky.actor
            coEvery {
                actorNamespace.getProfile(any<AppBskyActorGetProfileParameters>())
            } coAnswers { deferredResponse.await() }

            val profileJob = async { repository.getProfile(aliceDid) }
            runCurrent()

            activeDid = bobDid
            deferredResponse.complete(
                ATProtoResponse(
                    responseCode = 200,
                    data =
                        AppBskyActorDefsProfileViewDetailed(
                            did = DID.parse(bobDid),
                            handle = Handle("bob.bsky.social"),
                            followsCount = 25L,
                        ),
                ),
            )

            val result = profileJob.await()
            assertTrue(result.isSuccess)
            verify(exactly = 0) { followProgressGuideRepository.syncFollowCount(any(), any()) }
        }
}
