package com.nuvio.tv.ui.screens.player

import com.nuvio.tv.domain.model.Video
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerPostPlayModelsTest {
    @Test
    fun `running analyzer suppresses fallback timing`() {
        val timing = CreditTimingUiState(status = CreditTimingStatus.RUNNING)

        assertEquals(false, authoritativeEndActionDecision(timing, positionMs = 9_999_999L))
    }

    @Test
    fun `running analyzer uses cross release estimate when available`() {
        val timing = CreditTimingUiState(
            status = CreditTimingStatus.RUNNING,
            creditsStartMs = 6_300_000L,
            finalCreditsStartMs = 6_700_000L,
            hasPostCreditScenes = true
        )

        assertFalse(authoritativeEndActionDecision(timing, 6_699_999L)!!)
        assertTrue(authoritativeEndActionDecision(timing, 6_700_000L)!!)
    }

    @Test
    fun `final credit boundary is used instead of initial credits`() {
        val timing = CreditTimingUiState(
            status = CreditTimingStatus.COMPLETE,
            creditsStartMs = 6_297_575L,
            finalCreditsStartMs = 6_695_575L,
            hasPostCreditScenes = true
        )

        assertFalse(authoritativeEndActionDecision(timing, 6_297_575L)!!)
        assertFalse(authoritativeEndActionDecision(timing, 6_695_574L)!!)
        assertTrue(authoritativeEndActionDecision(timing, 6_695_575L)!!)
    }

    @Test
    fun `fallback status delegates to legacy timing`() {
        val timing = CreditTimingUiState(status = CreditTimingStatus.FALLBACK)

        assertNull(authoritativeEndActionDecision(timing, positionMs = 1_000L))
    }

    @Test
    fun `failed exact analysis retains cross release estimate`() {
        val timing = CreditTimingUiState(
            status = CreditTimingStatus.FALLBACK,
            finalCreditsStartMs = 6_700_000L
        )

        assertFalse(authoritativeEndActionDecision(timing, 6_699_999L)!!)
        assertTrue(authoritativeEndActionDecision(timing, 6_700_000L)!!)
    }

    @Test
    fun `content key is stable across episode releases`() {
        val first = buildCreditAnalyzerContentKey(
            contentType = "series",
            contentId = "tmdb:123",
            videoId = "release-one",
            season = 1,
            episode = 4
        )
        val second = buildCreditAnalyzerContentKey(
            contentType = "tv",
            contentId = "TMDB:123",
            videoId = "release-two",
            season = 1,
            episode = 4
        )

        assertEquals(first, second)
        assertEquals(64, first?.length)
    }

    @Test
    fun `content key separates episodes`() {
        val first = buildCreditAnalyzerContentKey(
            contentType = "series",
            contentId = "tmdb:123",
            videoId = null,
            season = 1,
            episode = 4
        )
        val next = buildCreditAnalyzerContentKey(
            contentType = "series",
            contentId = "tmdb:123",
            videoId = null,
            season = 1,
            episode = 5
        )

        assertTrue(first != next)
    }

    @Test
    fun `credit rating prompt starts two seconds into final credits`() {
        val state = PlayerUiState(
            contentType = "movie",
            isRatingProviderConnected = true,
            creditTiming = CreditTimingUiState(
                status = CreditTimingStatus.COMPLETE,
                finalCreditsStartMs = 6_700_000L
            )
        )

        assertFalse(shouldShowCreditRatingPrompt(state, 6_699_999L))
        assertTrue(shouldShowCreditRatingPrompt(state, 6_700_000L))
    }

    @Test
    fun `credit rating prompt starts only on final episode of latest aired season`() {
        val episodes = listOf(episode(season = 1, number = 1), episode(season = 1, number = 2))
        val base = PlayerUiState(
            contentType = "series",
            currentSeason = 1,
            currentEpisode = 1,
            episodesAll = episodes,
            isRatingProviderConnected = true,
            creditTiming = CreditTimingUiState(
                status = CreditTimingStatus.COMPLETE,
                finalCreditsStartMs = 2_400_000L
            )
        )

        assertFalse(shouldShowCreditRatingPrompt(base, 2_400_000L))
        assertTrue(
            shouldShowCreditRatingPrompt(
                base.copy(currentEpisode = 2),
                2_402_000L
            )
        )
    }

    @Test
    fun `older season finale is not rating eligible when a later season has aired`() {
        val episodes = listOf(
            episode(season = 1, number = 1),
            episode(season = 1, number = 2),
            episode(season = 2, number = 1)
        )

        assertFalse(
            isRatingPromptEligibleContent(
                contentType = "series",
                currentSeason = 1,
                currentEpisode = 2,
                episodes = episodes
            )
        )
    }

    @Test
    fun `future announced season does not block rating current completed season`() {
        val episodes = listOf(
            episode(season = 2, number = 1, released = "2026-01-01"),
            episode(season = 2, number = 2, released = "2026-01-08"),
            episode(season = 3, number = 1, released = "2099-01-01")
        )

        assertTrue(
            isRatingPromptEligibleContent(
                contentType = "series",
                currentSeason = 2,
                currentEpisode = 2,
                episodes = episodes
            )
        )
    }

    @Test
    fun `unfinished current season is not rating eligible`() {
        val episodes = listOf(
            episode(season = 2, number = 1, released = "2026-01-01"),
            episode(season = 2, number = 2, released = "2026-01-08"),
            episode(season = 2, number = 3, released = "2099-01-01")
        )

        assertFalse(
            isRatingPromptEligibleContent(
                contentType = "series",
                currentSeason = 2,
                currentEpisode = 2,
                episodes = episodes
            )
        )
    }

    @Test
    fun `handled credit rating prompt does not reopen`() {
        val state = PlayerUiState(
            contentType = "movie",
            isRatingProviderConnected = true,
            creditRatingPromptHandled = true,
            creditTiming = CreditTimingUiState(
                status = CreditTimingStatus.COMPLETE,
                finalCreditsStartMs = 6_700_000L
            )
        )

        assertFalse(shouldShowCreditRatingPrompt(state, 6_700_000L))
    }

    @Test
    fun `credit rating transition blocks natural completion and end actions`() {
        val state = PlayerUiState(
            ratingOverlayDestination = RatingOverlayDestination.POST_PLAY
        )

        assertTrue(state.blocksNaturalCompletion)
        assertTrue(state.blocksEndActionForRating)
    }

    @Test
    fun `terminal eof offers rating after complete post credit scene with no final credits`() {
        val state = PlayerUiState(
            playbackEnded = true,
            contentType = "movie",
            isRatingProviderConnected = true,
            naturalEndRatingCheckPending = true,
            creditTiming = CreditTimingUiState(
                status = CreditTimingStatus.COMPLETE,
                creditsStartMs = 100_000L,
                finalCreditsStartMs = null,
                hasPostCreditScenes = true,
                postCreditScenes = listOf(
                    PostCreditSceneTiming(
                        startMs = 140_000L,
                        endMs = 180_000L
                    )
                )
            )
        )

        assertTrue(shouldShowNaturalEndRatingPrompt(state))
        assertTrue(state.blocksNaturalCompletion)
    }

    @Test
    fun `terminal eof does not repeat an already handled rating prompt`() {
        val state = PlayerUiState(
            playbackEnded = true,
            contentType = "movie",
            isRatingProviderConnected = true,
            creditRatingPromptHandled = true
        )

        assertFalse(shouldShowNaturalEndRatingPrompt(state))
    }

    @Test
    fun `terminal eof waits only for intentional post play preload after rating`() {
        val state = PlayerUiState(
            playbackEnded = true,
            contentType = "movie",
            isRatingProviderConnected = true,
            creditRatingPromptHandled = true,
            manualEndActionRequested = true,
            isPostPlayRecommendationLoading = true
        )

        assertTrue(state.blocksNaturalCompletion)
    }

    @Test
    fun `terminal eof releases when intentional post play preload is no longer active`() {
        val state = PlayerUiState(
            playbackEnded = true,
            contentType = "movie",
            isRatingProviderConnected = true,
            creditRatingPromptHandled = true,
            manualEndActionRequested = true,
            isPostPlayRecommendationLoading = false,
            isPostPlayRecommendationVisible = false
        )

        assertFalse(state.blocksNaturalCompletion)
    }

    @Test
    fun `true eof ignores transient background completion blockers`() {
        val state = PlayerUiState(
            playbackEnded = true,
            isPostPlayRecommendationLoading = true,
            creditTiming = CreditTimingUiState(
                status = CreditTimingStatus.RUNNING
            )
        )

        assertFalse(state.blocksNaturalCompletion)
    }

    @Test
    fun `transient completion blockers still block before eof`() {
        val state = PlayerUiState(
            playbackEnded = false,
            isPostPlayRecommendationLoading = true,
            creditTiming = CreditTimingUiState(
                status = CreditTimingStatus.RUNNING
            )
        )

        assertTrue(state.blocksNaturalCompletion)
    }

    @Test
    fun `visible post play still owns screen at eof`() {
        val state = PlayerUiState(
            playbackEnded = true,
            isPostPlayRecommendationVisible = true
        )

        assertTrue(state.blocksNaturalCompletion)
    }

    @Test
    fun `manual near end exit starts post play for a movie`() {
        val state = PlayerUiState(contentType = "movie")

        assertFalse(shouldStartManualEndAction(state, 84_999L, 100_000L))
        assertTrue(shouldStartManualEndAction(state, 85_000L, 100_000L))
    }

    @Test
    fun `movie back requires known initial credits boundary`() {
        val state = PlayerUiState(
            contentType = "movie",
            creditTiming = CreditTimingUiState(
                status = CreditTimingStatus.COMPLETE,
                creditsStartMs = 600_000L,
                finalCreditsStartMs = 660_000L
            )
        )

        assertFalse(shouldStartManualEndAction(state, 479_999L, 700_000L))
        assertFalse(shouldStartManualEndAction(state, 480_000L, 700_000L))
        assertFalse(shouldStartManualEndAction(state, 599_999L, 700_000L))
        assertTrue(shouldStartManualEndAction(state, 600_000L, 700_000L))
    }

    @Test
    fun `movie back during cached post credit timing starts post play`() {
        val state = PlayerUiState(
            contentType = "movie",
            creditTiming = CreditTimingUiState(
                status = CreditTimingStatus.RUNNING,
                creditsStartMs = 90_000L,
                finalCreditsStartMs = 99_000L,
                hasPostCreditScenes = true,
                postCreditScenes = listOf(
                    PostCreditSceneTiming(
                        startMs = 94_000L,
                        endMs = 96_000L
                    )
                )
            )
        )

        assertTrue(shouldStartManualEndAction(state, 95_000L, 100_000L))
    }

    @Test
    fun `handled rating still allows movie post play until recommendations are dismissed`() {
        val state = PlayerUiState(
            contentType = "movie",
            creditRatingPromptHandled = true
        )

        assertTrue(shouldStartManualEndAction(state, 95_000L, 100_000L))
        assertFalse(
            shouldStartManualEndAction(
                state.copy(postPlayRecommendationDismissed = true),
                95_000L,
                100_000L
            )
        )
    }

    @Test
    fun `return to video suppresses automatic prompt but permits later near end Back`() {
        val initial = PlayerUiState(
            contentType = "movie",
            isRatingProviderConnected = true,
            showRatingOverlay = true,
            ratingOverlayDestination = RatingOverlayDestination.POST_PLAY,
            creditTiming = CreditTimingUiState(
                status = CreditTimingStatus.RUNNING,
                creditsStartMs = 90_000L,
                finalCreditsStartMs = 95_000L
            )
        )
        val resumed = resumePlaybackAfterRatingPrompt(initial)

        assertFalse(resumed.showRatingOverlay)
        assertNull(resumed.ratingOverlayDestination)
        assertNull(resumed.pendingRating)
        assertFalse(resumed.showPlayerBlackout)
        assertTrue(resumed.creditRatingPromptHandled)
        assertTrue(resumed.ratingReturnedToVideo)
        assertTrue(resumed.postPlayRecommendationDismissed)
        assertFalse(resumed.manualEndActionRequested)
        assertFalse(shouldShowCreditRatingPrompt(resumed, 95_000L))
        assertTrue(shouldOfferManualEndRating(resumed))
        assertTrue(shouldStartManualEndAction(resumed, 95_000L, 100_000L))
    }

    @Test
    fun `later deliberate Back after return reoffers rating regardless of position`() {
        val state = PlayerUiState(
            contentType = "movie",
            creditRatingPromptHandled = true,
            ratingReturnedToVideo = true,
            postPlayRecommendationDismissed = true,
            isRatingProviderConnected = true,
            creditTiming = CreditTimingUiState(
                status = CreditTimingStatus.COMPLETE,
                creditsStartMs = 600_000L,
                finalCreditsStartMs = 650_000L
            )
        )

        // The cached credit boundary may have been wrong: a deliberate exit
        // should never strand the user without the rating -> More Like This flow.
        assertTrue(shouldStartManualEndAction(state, 200_000L, 700_000L))
        assertTrue(shouldStartManualEndAction(state, 0L, 700_000L))
        assertTrue(shouldStartManualEndAction(state, 200_000L, 0L))
        assertTrue(shouldOfferManualEndRating(state))

        // Ordinary Back, including after an intentionally dismissed More Like
        // This screen, retains the normal near-end and dismissal rules.
        assertFalse(shouldStartManualEndAction(
            state.copy(ratingReturnedToVideo = false, postPlayRecommendationDismissed = false),
            200_000L,
            700_000L
        ))
        assertFalse(shouldStartManualEndAction(
            state.copy(ratingReturnedToVideo = false),
            650_000L,
            700_000L
        ))
    }

    @Test
    fun `manual Back reoffers a previously returned rating only when eligible`() {
        val state = PlayerUiState(
            contentType = "movie",
            isRatingProviderConnected = true,
            creditRatingPromptHandled = true,
            ratingReturnedToVideo = true
        )
        assertTrue(shouldOfferManualEndRating(state))
        assertFalse(shouldOfferManualEndRating(state.copy(isRatingProviderConnected = false)))
        assertFalse(shouldOfferManualEndRating(state.copy(ratingReturnedToVideo = false)))
        assertFalse(shouldOfferManualEndRating(state.copy(
            contentType = "series",
            currentSeason = null,
            currentEpisode = null
        )))
    }

    @Test
    fun `return to video reoffers rating at natural EOF but handled rating does not`() {
        val state = PlayerUiState(
            playbackEnded = true,
            contentType = "movie",
            isRatingProviderConnected = true,
            creditRatingPromptHandled = true,
            ratingReturnedToVideo = true
        )
        assertTrue(shouldReserveNaturalEndRatingPrompt(state))
        assertTrue(shouldShowNaturalEndRatingPrompt(state))
        assertFalse(shouldReserveNaturalEndRatingPrompt(
            state.copy(ratingReturnedToVideo = false)
        ))
    }

    @Test
    fun `returning from exit-player rating does not enable post-play reentry`() {
        val state = PlayerUiState(
            contentType = "movie",
            showRatingOverlay = true,
            ratingOverlayDestination = RatingOverlayDestination.EXIT_PLAYER
        )
        val resumed = resumePlaybackAfterRatingPrompt(state)
        assertFalse(resumed.ratingReturnedToVideo)
        assertFalse(resumed.postPlayRecommendationDismissed)
        assertNull(resumed.ratingOverlayDestination)
    }

    @Test
    fun `dismissed More Like This remains final without a return-to-video marker`() {
        val state = PlayerUiState(
            contentType = "movie",
            creditRatingPromptHandled = true,
            postPlayRecommendationDismissed = true
        )
        assertFalse(shouldStartManualEndAction(state, 95_000L, 100_000L))
    }

    @Test
    fun `rating buttons ignore stale presses during return or transition`() {
        assertTrue(canAcceptRatingOverlayAction(
            visible = true, exiting = false, dismissing = false, returningToVideo = false
        ))
        assertFalse(canAcceptRatingOverlayAction(
            visible = false, exiting = false, dismissing = false, returningToVideo = false
        ))
        assertFalse(canAcceptRatingOverlayAction(
            visible = true, exiting = true, dismissing = false, returningToVideo = false
        ))
        assertFalse(canAcceptRatingOverlayAction(
            visible = true, exiting = false, dismissing = true, returningToVideo = false
        ))
        assertFalse(canAcceptRatingOverlayAction(
            visible = true, exiting = false, dismissing = false, returningToVideo = true
        ))
    }

    @Test
    fun `ordinary episode back never enters manual end flow even when analyzer looks late`() {
        val state = PlayerUiState(
            contentType = "series",
            currentSeason = 1,
            currentEpisode = 1,
            nextEpisode = NextEpisodeInfo(
                videoId = "episode-1-2",
                season = 1,
                episode = 2,
                title = "Episode 2",
                thumbnail = null,
                overview = null,
                released = "2026-01-01",
                hasAired = true,
                unairedMessage = null
            ),
            creditTiming = CreditTimingUiState(
                status = CreditTimingStatus.COMPLETE,
                finalCreditsStartMs = 96_000L
            )
        )

        assertFalse(shouldStartManualEndAction(state, 84_999L, 100_000L))
        assertFalse(shouldStartManualEndAction(state, 95_000L, 100_000L))
        assertFalse(shouldStartManualEndAction(state, 96_000L, 100_000L))
    }

    @Test
    fun `ordinary episode near end does not override without a late analyzer timestamp`() {
        val base = PlayerUiState(
            contentType = "series",
            currentSeason = 1,
            currentEpisode = 1,
            nextEpisode = NextEpisodeInfo(
                videoId = "episode-1-2",
                season = 1,
                episode = 2,
                title = "Episode 2",
                thumbnail = null,
                overview = null,
                released = "2026-01-01",
                hasAired = true,
                unairedMessage = null
            )
        )

        assertFalse(shouldStartManualEndAction(base, 95_000L, 100_000L))

        assertFalse(
            shouldStartManualEndAction(
                base.copy(
                    creditTiming = CreditTimingUiState(
                        status = CreditTimingStatus.COMPLETE,
                        finalCreditsStartMs = 94_000L
                    )
                ),
                95_000L,
                100_000L
            )
        )
    }

    @Test
    fun `manual near end exit is limited to final season episode`() {
        val episodes = listOf(episode(season = 1, number = 1), episode(season = 1, number = 2))
        val state = PlayerUiState(
            contentType = "series",
            currentSeason = 1,
            currentEpisode = 1,
            episodesAll = episodes
        )

        assertFalse(shouldStartManualEndAction(state, 95_000L, 100_000L))
        assertTrue(
            shouldStartManualEndAction(
                state.copy(currentEpisode = 2),
                95_000L,
                100_000L
            )
        )
    }

    @Test
    fun `series finale back requires initial credits boundary`() {
        val episodes = listOf(
            episode(season = 1, number = 1),
            episode(season = 1, number = 2)
        )
        val state = PlayerUiState(
            contentType = "series",
            currentSeason = 1,
            currentEpisode = 2,
            episodesAll = episodes,
            creditTiming = CreditTimingUiState(
                status = CreditTimingStatus.COMPLETE,
                creditsStartMs = 600_000L,
                finalCreditsStartMs = 660_000L,
                hasPostCreditScenes = true,
                postCreditScenes = listOf(
                    PostCreditSceneTiming(
                        startMs = 630_000L,
                        endMs = 645_000L
                    )
                )
            )
        )

        assertFalse(shouldStartManualEndAction(state, 479_999L, 700_000L))
        assertFalse(shouldStartManualEndAction(state, 480_000L, 700_000L))
        assertFalse(shouldStartManualEndAction(state, 599_999L, 700_000L))
        assertTrue(shouldStartManualEndAction(state, 600_000L, 700_000L))
    }

    @Test
    fun `series finale running analyzer requires cached initial boundary`() {
        val episodes = listOf(
            episode(season = 1, number = 1),
            episode(season = 1, number = 2)
        )
        val state = PlayerUiState(
            contentType = "series",
            currentSeason = 1,
            currentEpisode = 2,
            episodesAll = episodes,
            creditTiming = CreditTimingUiState(
                status = CreditTimingStatus.RUNNING,
                creditsStartMs = 600_000L,
                finalCreditsStartMs = 660_000L
            )
        )

        assertFalse(shouldStartManualEndAction(state, 479_999L, 700_000L))
        assertFalse(shouldStartManualEndAction(state, 480_000L, 700_000L))
        assertFalse(shouldStartManualEndAction(state, 599_999L, 700_000L))
        assertTrue(shouldStartManualEndAction(state, 600_000L, 700_000L))
    }

    @Test
    fun `series finale running analyzer without timing falls back to 85 percent`() {
        val episodes = listOf(
            episode(season = 1, number = 1),
            episode(season = 1, number = 2)
        )
        val state = PlayerUiState(
            contentType = "series",
            currentSeason = 1,
            currentEpisode = 2,
            episodesAll = episodes,
            creditTiming = CreditTimingUiState(
                status = CreditTimingStatus.RUNNING
            )
        )

        assertFalse(shouldStartManualEndAction(state, 84_999L, 100_000L))
        assertTrue(shouldStartManualEndAction(state, 85_000L, 100_000L))
    }

    @Test
    fun `series finale analyzer failure without timing falls back to 85 percent`() {
        val episodes = listOf(
            episode(season = 1, number = 1),
            episode(season = 1, number = 2)
        )
        val state = PlayerUiState(
            contentType = "series",
            currentSeason = 1,
            currentEpisode = 2,
            episodesAll = episodes,
            creditTiming = CreditTimingUiState(
                status = CreditTimingStatus.FALLBACK
            )
        )

        assertFalse(shouldStartManualEndAction(state, 84_999L, 100_000L))
        assertTrue(shouldStartManualEndAction(state, 85_000L, 100_000L))
    }

    @Test
    fun `completed timing without a timestamp still uses 85 percent fallback`() {
        val episodes = listOf(
            episode(season = 1, number = 1),
            episode(season = 1, number = 2)
        )
        val state = PlayerUiState(
            contentType = "series",
            currentSeason = 1,
            currentEpisode = 2,
            episodesAll = episodes,
            creditTiming = CreditTimingUiState(
                status = CreditTimingStatus.COMPLETE
            )
        )

        assertFalse(shouldStartManualEndAction(state, 84_999L, 100_000L))
        assertTrue(shouldStartManualEndAction(state, 85_000L, 100_000L))
    }

    @Test
    fun `explicit next up play skips automatic countdown`() {
        assertTrue(shouldRunNextEpisodeAutoPlayCountdown(userInitiated = false))
        assertFalse(shouldRunNextEpisodeAutoPlayCountdown(userInitiated = true))
    }

    private fun episode(
        season: Int,
        number: Int,
        released: String? = null
    ): Video = Video(
        id = "episode-$season-$number",
        title = "Episode $number",
        released = released,
        thumbnail = null,
        season = season,
        episode = number,
        overview = null
    )
    @Test
    fun `terminal eof reserves rating before provider recheck`() {
        val state = PlayerUiState(
            playbackEnded = true,
            contentType = "movie",
            isRatingProviderConnected = false,
            creditRatingPromptHandled = false
        )

        assertTrue(shouldReserveNaturalEndRatingPrompt(state))
        assertFalse(shouldShowNaturalEndRatingPrompt(state))
    }

    @Test
    fun `terminal rating pending state blocks natural completion`() {
        val state = PlayerUiState(
            playbackEnded = true,
            contentType = "movie",
            naturalEndRatingCheckPending = true
        )

        assertTrue(state.blocksNaturalCompletion)
    }

    @Test
    fun `film alias is eligible for terminal movie rating`() {
        assertTrue(
            isRatingPromptEligibleContent(
                contentType = "film",
                currentSeason = null,
                currentEpisode = null,
                episodes = emptyList()
            )
        )
    }

    @Test
    fun `post play reveal pending owns ended player until dissolve starts`() {
        val state = PlayerUiState(
            playbackEnded = true,
            postPlayRevealPending = true
        )

        assertTrue(state.blocksNaturalCompletion)
    }

}
