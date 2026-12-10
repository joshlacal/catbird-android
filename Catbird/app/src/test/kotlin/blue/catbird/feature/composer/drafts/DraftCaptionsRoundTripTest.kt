package blue.catbird.feature.composer.drafts

import android.net.Uri
import blue.catbird.data.repository.DeviceIdProvider
import blue.catbird.data.repository.DraftMediaStore
import blue.catbird.data.repository.DraftRepository
import blue.catbird.data.repository.DraftSummary
import blue.catbird.feature.composer.state.ComposerPostDraft
import blue.catbird.feature.composer.state.ComposerThreadState
import blue.catbird.feature.composer.state.ComposerVideoState
import blue.catbird.feature.composer.state.VideoCaption
import blue.catbird.petrel.core.types.Language
import blue.catbird.petrel.generated.AppBskyDraftDefsDraft
import blue.catbird.petrel.generated.AppBskyDraftDefsDraftEmbedCaption
import blue.catbird.petrel.generated.AppBskyDraftDefsDraftEmbedLocalRef
import blue.catbird.petrel.generated.AppBskyDraftDefsDraftEmbedVideo
import blue.catbird.petrel.generated.AppBskyDraftDefsDraftPost
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class DraftCaptionsRoundTripTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val enText =
        """
        WEBVTT

        00:00.000 --> 00:01.000
        Hello

        """.trimIndent()

    private fun stateWith(captions: List<VideoCaption>): ComposerThreadState {
        val video = tmp.newFile("clip.mp4")
        return ComposerThreadState(
            posts =
                listOf(
                    ComposerPostDraft(
                        id = "p1",
                        video = ComposerVideoState.Idle(uri = Uri.fromFile(video).toString(), captions = captions),
                        videoLocalRefPath = "video:abc",
                    ),
                ),
        )
    }

    private fun captionFile(
        name: String,
        text: String,
    ): File = tmp.newFile(name).apply { writeText(text) }

    @Test
    fun `captions survive draft save and restore with their files`() {
        val en = captionFile("en.vtt", enText)
        val longText = "WEBVTT\n\n" + "a".repeat(12_000)
        val ja = captionFile("ja.vtt", longText)
        val state =
            stateWith(
                listOf(
                    VideoCaption("en", Uri.fromFile(en).toString()),
                    VideoCaption("ja", Uri.fromFile(ja).toString()),
                ),
            )

        val (draft, mediaMap) = DraftMapper.toServerDraft(state, "dev-1", "Pixel")

        val enRef = DraftMapper.captionRefPath("video:abc", "en")
        val jaRef = DraftMapper.captionRefPath("video:abc", "ja")
        assertEquals(Uri.fromFile(en), mediaMap[enRef])
        assertEquals(Uri.fromFile(ja), mediaMap[jaRef])
        assertEquals(setOf("video:abc", enRef, jaRef), DraftMapper.localRefs(state))
        val draftCaptions = draft.posts[0].embedVideos!![0].captions!!
        assertEquals(enText, draftCaptions[0].content)
        // Over the draft lexicon's 10000-char content cap: kept only as the local copy.
        assertEquals("", draftCaptions[1].content)

        // Simulate the DraftMediaStore copies.
        val stored = tmp.newFolder("store")
        val loaded =
            mapOf(
                "video:abc" to tmp.newFile("stored-video.mp4"),
                enRef to File(stored, "en").apply { writeText(enText) },
                jaRef to File(stored, "ja").apply { writeText(longText) },
            )
        val restored = DraftMapper.fromServerDraft(draft, loaded).posts[0].video!!
        assertEquals(listOf("en", "ja"), restored.captions.map { it.lang })
        assertEquals(enText, File(Uri.parse(restored.captions[0].vttUri).path!!).readText())
        assertEquals(longText, File(Uri.parse(restored.captions[1].vttUri).path!!).readText())
    }

    @Test
    fun `caption without a local file is dropped instead of keeping a dead uri`() {
        val state = stateWith(listOf(VideoCaption("en", Uri.fromFile(captionFile("en.vtt", enText)).toString())))
        val (draft, _) = DraftMapper.toServerDraft(state, "dev-1", "Pixel")
        val restored = DraftMapper.fromServerDraft(draft, mapOf("video:abc" to tmp.newFile("v.mp4")))
        assertTrue(
            restored.posts[0]
                .video!!
                .captions
                .isEmpty(),
        )
    }

    @Test
    fun `repository restores inline caption content into the media store`() =
        runTest {
            val app = RuntimeEnvironment.getApplication()
            val mediaStore = DraftMediaStore(app)
            val videoSource = captionFile("source.mp4", "video-bytes")
            mediaStore.save("video:xyz", Uri.fromFile(videoSource))
            val draft =
                AppBskyDraftDefsDraft(
                    posts =
                        listOf(
                            AppBskyDraftDefsDraftPost(
                                text = "",
                                embedVideos =
                                    listOf(
                                        AppBskyDraftDefsDraftEmbedVideo(
                                            localRef = AppBskyDraftDefsDraftEmbedLocalRef(path = "video:xyz"),
                                            captions = listOf(AppBskyDraftDefsDraftEmbedCaption(lang = Language("fr"), content = enText)),
                                        ),
                                    ),
                            ),
                        ),
                )
            val frRef = DraftMapper.captionRefPath("video:xyz", "fr")
            val summary =
                DraftSummary(
                    id = "d1",
                    createdAt = "",
                    updatedAt = "",
                    draft = draft,
                    postCount = 1,
                    mediaCount = 1,
                    hasMissingMedia = false,
                    isOriginatingDevice = true,
                    previewText = "",
                    localRefs = setOf("video:xyz", frRef),
                )
            val repo = DraftRepository(mockk(relaxed = true), mediaStore, mockk<DeviceIdProvider>(relaxed = true))

            val caption =
                repo
                    .loadDraftState(summary)
                    .posts[0]
                    .video!!
                    .captions
                    .single()

            assertEquals("fr", caption.lang)
            assertEquals(enText, File(Uri.parse(caption.vttUri).path!!).readText())
            // Re-saving a restored draft must not truncate the stored copy onto itself.
            mediaStore.save(frRef, Uri.parse(caption.vttUri))
            assertEquals(enText, mediaStore.load(frRef)!!.readText())
        }
}
