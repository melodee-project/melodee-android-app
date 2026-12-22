package org.melodee.android.live.api

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.melodee.core.auth.DevicePollOutcome

class MelodeeApiTest {
    private lateinit var server: MockWebServer
    private lateinit var origin: ServerOrigin
    private lateinit var api: MelodeeApi

    @Before fun setUp() {
        server = MockWebServer().apply { start() }
        origin = OriginPolicy.normalize(server.url("/").toString(), allowInsecureLoopback = true).getOrThrow()
        api = MelodeeApi(OkHttpClient.Builder().callTimeout(5, TimeUnit.SECONDS).build())
    }

    @After fun tearDown() {
        server.shutdown()
    }

    @Test fun `auth capabilities is a public get with no credential`() = runTest {
        server.enqueue(json("""
            {"magicLink":{"enabled":false},"recovery":{"enabled":false},
             "passkey":{"enabled":true,"rpId":"music.example","origin":"https://music.example",
                        "protectedStorageWritable":true},
             "google":{"enabled":false,"browserReturnUrl":null},
             "browserSessions":true,"bootstrap":"complete"}
        """))
        val capabilities = api.authCapabilities(origin)
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/v1/auth/capabilities", request.path)
        assertNull(request.getHeader("Authorization"))
        assertTrue(capabilities.passkey.enabled)
        assertEquals("complete", capabilities.bootstrap)
    }

    @Test fun `device code request uses the documented public client body`() = runTest {
        server.enqueue(json("""
            {"deviceCode":"device-1","userCode":"ABCD-EFGH",
             "verificationUri":"https://music.example/auth/device","expiresIn":600,"interval":5}
        """))
        val code = api.requestDeviceCode(origin, "melodee-android", listOf("catalog.read"))
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/v1/auth/device/code", request.path)
        val body = request.body.readUtf8()
        assertTrue(body.contains("\"clientId\":\"melodee-android\""))
        assertTrue(body.contains("\"scopes\":[\"catalog.read\"]"))
        assertEquals("ABCD-EFGH", code.userCode)
        assertEquals(600, code.expiresIn)
        assertEquals(5, code.interval)
    }

    @Test fun `device token poll classifies oauth machine codes`() = runTest {
        server.enqueue(json("""{"error":{"code":"authorization_pending","message":"pending"}}""", 400))
        assertEquals(DevicePollOutcome.Pending, api.pollDeviceToken(origin, "melodee-android", "d"))

        server.enqueue(json("""{"error":{"code":"slow_down","message":"slow"}}""", 400))
        assertEquals(DevicePollOutcome.SlowDown, api.pollDeviceToken(origin, "melodee-android", "d"))

        server.enqueue(json("""{"error":{"code":"access_denied","message":"no"}}""", 400))
        assertEquals(DevicePollOutcome.Denied, api.pollDeviceToken(origin, "melodee-android", "d"))

        server.enqueue(json("""{"error":{"code":"expired_token","message":"gone"}}""", 400))
        assertEquals(DevicePollOutcome.Expired, api.pollDeviceToken(origin, "melodee-android", "d"))

        server.enqueue(json("""{"error":{"code":"invalid_client","message":"unregistered"}}""", 400))
        val invalid = api.pollDeviceToken(origin, "melodee-android", "d")
        assertTrue(invalid is DevicePollOutcome.Failed && invalid.code == "invalid_client")

        server.enqueue(
            json(
                """{"accessToken":"issued","tokenType":"Bearer","expiresIn":2592000,"scopes":["catalog.read"]}""",
                200,
            ),
        )
        val approved = api.pollDeviceToken(origin, "melodee-android", "d")
        assertTrue(approved is DevicePollOutcome.Approved)
        approved as DevicePollOutcome.Approved
        assertEquals("issued", approved.accessToken)
        assertEquals(2_592_000, approved.expiresInSeconds)
        assertEquals(listOf("catalog.read"), approved.scopes)

        val tokenRequest = server.takeRequest()
        assertEquals("/api/v1/auth/device/token", tokenRequest.path)
        val body = tokenRequest.body.readUtf8()
        assertTrue(body.contains("\"deviceCode\":\"d\""))
        assertTrue(body.contains("\"clientId\":\"melodee-android\""))
    }

    @Test fun `releases use an opaque cursor and never a page number`() = runTest {
        server.enqueue(json("""
            {"items":[{"id":"release-1","title":"Northern Lights","kind":"real",
              "classification":"studio","originalYear":2021,"revision":3,
              "mainArtist":{"id":"artist-1","name":"Aurora"}}],"nextCursor":"cursor-2"}
        """))
        val page = api.releases(origin, "token", limit = 25, cursor = "cursor-1")
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        val path = request.path!!
        assertTrue(path.startsWith("/api/v1/releases?"))
        assertTrue(path.contains("limit=25"))
        assertTrue(path.contains("cursor=cursor-1"))
        assertFalse(path.contains("page="))
        assertFalse(path.contains("sort="))
        assertEquals("Bearer token", request.getHeader("Authorization"))
        assertEquals(1, page.items.size)
        assertEquals("Aurora", page.items.first().mainArtist.name)
        assertEquals("cursor-2", page.nextCursor)
    }

    @Test fun `artist and release lists forward additive sort parameters`() = runTest {
        server.enqueue(json("""
            {"items":[{"id":"artist-1","name":"Aurora"}],"nextCursor":null}
        """))
        api.artists(origin, "token", 25, sort = "created", direction = "desc")
        var path = server.takeRequest().path!!
        assertTrue(path.contains("sort=created"))
        assertTrue(path.contains("direction=desc"))

        server.enqueue(json("""
            {"items":[{"id":"release-1","title":"Northern Lights","kind":"real",
              "classification":"studio","originalYear":2021,"revision":3,
              "mainArtist":{"id":"artist-1","name":"Aurora"},"hasPrimaryArtwork":false,
              "createdAtMillis":1,"updatedAtMillis":2}],"nextCursor":null}
        """))
        val releases = api.releases(
            origin, "token", 25, sort = "originalYear", direction = "desc",
        )
        path = server.takeRequest().path!!
        assertTrue(path.contains("sort=originalYear"))
        assertTrue(path.contains("direction=desc"))
        assertEquals(false, releases.items.single().hasPrimaryArtwork)
    }

    @Test fun `release detail keeps membership order and disc positions`() = runTest {
        server.enqueue(json("""
            {"id":"release-1","title":"Album","kind":"real","classification":"studio","originalYear":1999,
             "revision":2,"mainArtist":{"id":"artist-1","name":"Artist"},
             "listenerState":{"favorite":true,"rating":3,"disliked":false,"pinned":true},
             "hasPrimaryArtwork":true,"trackCount":2,"runtimeMs":540000,"runtimeKnownTrackCount":2,
             "tracks":[
               {"id":"m-1","discNumber":1,"position":1,"isAddition":false,"track":{"id":"t-1","title":"One"}},
               {"id":"m-2","discNumber":1,"position":2,"isAddition":false,"displayTitle":"Two (edit)","track":{"id":"t-2","title":"Two"}}]}
        """))
        val detail = api.release(origin, "token", "release-1")
        assertEquals("/api/v1/releases/release-1", server.takeRequest().path)
        assertEquals(listOf("t-1", "t-2"), detail.tracks.map { it.track.id })
        assertEquals("Two (edit)", detail.tracks[1].displayTitle)
        assertEquals(2, detail.tracks[1].position)
        assertEquals(3, detail.listenerState?.rating)
        assertTrue(detail.listenerState?.favorite == true)
        assertTrue(detail.listenerState?.pinned == true)
        assertEquals(2L, detail.trackCount)
        assertEquals(540_000L, detail.runtimeMs)
        assertEquals(2L, detail.runtimeKnownTrackCount)
        assertEquals(true, detail.hasPrimaryArtwork)
    }

    @Test fun `artist detail parses embedded listener state`() = runTest {
        server.enqueue(json("""
            {"id":"artist-1","name":"Aurora","kind":"group","revision":2,"aliases":[],
             "releases":{"items":[],"nextCursor":null},"releaseCount":0,"trackCreditCount":0,
             "listenerState":{"favorite":true,"rating":5,"disliked":false,"pinned":false}}
        """))
        val detail = api.artist(origin, "token", "artist-1")
        assertEquals("artist-1", detail.id)
        assertEquals(5, detail.listenerState?.rating)
        assertTrue(detail.listenerState?.favorite == true)
        assertTrue(detail.listenerState?.disliked == false)
        assertTrue(detail.listenerState?.pinned == false)
    }

    @Test fun `artist relationships parse verified facts and ignore additive fields`() = runTest {
        server.enqueue(json("""
            {"items":[{
              "id":"relationship-1","direction":"source","relationshipType":"member_of",
              "label":"Member of","sourceArtistId":"artist-1","targetArtistId":"artist-2",
              "relatedArtistId":"artist-2","relatedArtistName":"Borealis",
              "relatedArtistRetired":false,"startYear":2001,"startMonth":4,
              "ended":false,"verificationStatus":"verified","verifiedAtMillis":100,
              "createdAtMillis":101,"updatedAtMillis":102,
              "evidence":[{"sourceKind":"official_site","sourceRef":"https://example.test"}],
              "additiveFutureField":"ignored"
            }]}
        """))
        val relationships = api.artistRelationships(origin, "token", "artist-1")
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/v1/artists/artist-1/relationships", request.path)
        assertEquals("Bearer token", request.getHeader("Authorization"))
        val relationship = relationships.items.single()
        assertEquals("relationship-1", relationship.id)
        assertEquals("member_of", relationship.relationshipType)
        assertEquals("Member of", relationship.label)
        assertEquals("artist-2", relationship.relatedArtistId)
        assertEquals("Borealis", relationship.relatedArtistName)
        assertEquals(2001, relationship.startYear)
        assertEquals(102, relationship.updatedAtMillis)
    }

    @Test fun `random tracks send the eligible-set query and parse a bounded page`() = runTest {
        server.enqueue(json("""
            {"items":[{"id":"track-1","title":"Solar Wind","durationMs":198000,"favorite":false}],
             "nextCursor":null}
        """))
        val page = api.randomTracks(origin, "token", limit = 7, excludeDisliked = false)
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertTrue(request.path!!.startsWith("/api/v1/tracks/random?"))
        assertTrue(request.path!!.contains("limit=7"))
        assertTrue(request.path!!.contains("excludeDisliked=false"))
        assertEquals("Bearer token", request.getHeader("Authorization"))
        assertEquals("track-1", page.items.single().id)
        assertNull(page.nextCursor)
    }

    @Test fun `additive playback and list capabilities are explicit flags`() = runTest {
        server.enqueue(json("""
            {"apiVersion":"v1","serverVersion":"1.17.0","maxPageSize":100,
             "playlistListCounts":true,"seededRandomPaging":true,
             "nativePlaybackPresence":true}
        """))
        val capabilities = api.capabilities(origin, "token")
        assertTrue(capabilities.playlistListCounts)
        assertTrue(capabilities.seededRandomPaging)
        assertTrue(capabilities.nativePlaybackPresence)
    }

    @Test fun `seeded random paging sends the cursor and keeps its page cursor`() = runTest {
        server.enqueue(json("""
            {"items":[{"id":"track-2","title":"Second page","durationMs":198000}],
             "nextCursor":"cursor-2"}
        """))
        val page = api.randomTracks(
            origin,
            "token",
            limit = 100,
            seed = "mix-seed",
            cursor = "cursor-1",
            favoriteOnly = true,
        )
        val request = server.takeRequest()
        assertTrue(request.path!!.contains("seed=mix-seed"))
        assertTrue(request.path!!.contains("cursor=cursor-1"))
        assertTrue(request.path!!.contains("favoriteOnly=true"))
        assertEquals("cursor-2", page.nextCursor)
    }

    @Test fun `playlist list counts are opt-in and parsed as optional fields`() = runTest {
        server.enqueue(json("""
            {"items":[{"id":"playlist-1","kind":"dynamic","revision":4,"entryCount":0,
              "resultCount":25,"hasMoreMatches":true}],"nextCursor":null}
        """))
        val page = api.playlists(
            origin,
            "token",
            25,
            includeDynamicCounts = true,
        )
        val request = server.takeRequest()
        assertTrue(request.path!!.contains("includeDynamicCounts=true"))
        assertEquals(25, page.items.single().resultCount)
        assertEquals(true, page.items.single().hasMoreMatches)
    }

    @Test fun `playback presence is a body-carrying put and a guarded delete`() = runTest {
        server.enqueue(MockResponse().setResponseCode(204))
        api.putPlaybackPresence(
            origin,
            "token",
            PlaybackPresenceRequestDto(
                trackId = "track-1",
                playbackId = "playback-1",
                positionMs = 42_000,
                playedMs = 31_000,
                state = "playing",
            ),
        )
        val put = server.takeRequest()
        assertEquals("PUT", put.method)
        assertEquals("/api/v1/playback/presence", put.path)
        val body = put.body.readUtf8()
        assertTrue(body.contains("\"trackId\":\"track-1\""))
        assertTrue(body.contains("\"playbackId\":\"playback-1\""))
        assertTrue(body.contains("\"positionMs\":42000"))
        assertTrue(body.contains("\"playedMs\":31000"))
        assertTrue(body.contains("\"state\":\"playing\""))

        server.enqueue(MockResponse().setResponseCode(204))
        api.deletePlaybackPresence(origin, "token", "track-1", "playback-1")
        val delete = server.takeRequest()
        assertEquals("DELETE", delete.method)
        assertTrue(delete.path!!.startsWith("/api/v1/playback/presence?"))
        assertTrue(delete.path!!.contains("trackId=track-1"))
        assertTrue(delete.path!!.contains("playbackId=playback-1"))
    }

    @Test fun `track voice filters are server query parameters, never client scans`() = runTest {
        server.enqueue(json("""
            {"items":[{"id":"track-1","title":"Rosalinda's Eyes","durationMs":210000,
                       "favorite":false}],"nextCursor":null}
        """))
        val page = api.tracks(
            origin,
            "token",
            limit = 50,
            query = "Rosalinda",
            artist = "Billy Joel",
            release = "52nd Street",
        )
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        val path = request.path!!
        assertTrue(path.startsWith("/api/v1/tracks?"))
        assertTrue(path.contains("limit=50"))
        assertTrue(path.contains("q=Rosalinda"))
        assertTrue(path.contains("artist=Billy%20Joel"))
        assertTrue(path.contains("release=52nd%20Street"))
        assertFalse(path.contains("sort="))
        assertEquals("Bearer token", request.getHeader("Authorization"))
        assertEquals("track-1", page.items.single().id)
    }

    @Test fun `search is a get with q type limit and cursor`() = runTest {
        server.enqueue(json("""
            {"artists":[{"id":"artist-1","name":"Dune"}],"releases":[],"tracks":[],
             "nextCursors":{"artists":"artist-cursor"},
             "counts":{"artists":7,"releases":8,"tracks":9}}
        """))
        val result = api.search(origin, "token", "Dune", type = "artists", limit = 10, cursor = "c0")
        val path = server.takeRequest().path!!
        assertTrue(path.startsWith("/api/v1/search?"))
        assertTrue(path.contains("q=Dune"))
        assertTrue(path.contains("type=artists"))
        assertTrue(path.contains("limit=10"))
        assertTrue(path.contains("cursor=c0"))
        assertEquals(1, result.artists.size)
        assertEquals("artist-cursor", result.nextCursors.artists)
        assertNull(result.nextCursors.tracks)
        assertEquals(7L, result.counts?.artists)
        assertEquals(8L, result.counts?.releases)
        assertEquals(9L, result.counts?.tracks)
    }

    @Test fun `track detail parses the preferred immutable asset`() = runTest {
        server.enqueue(json("""
            {"id":"track-1","title":"Song","durationMs":123456,"favorite":true,"revision":7,
             "preferredAsset":{"id":"asset-1","format":"flac","digest":"abc123","playable":true,
                               "streamUrl":"/api/v1/tracks/track-1/stream?asset=asset-1"},
             "genres":["Rock"],"credits":[{"artistId":"artist-1","artistName":"Artist","role":"performer","position":1}],
             "memberships":[{"id":"m-1","releaseId":"release-1","releaseTitle":"Album","releaseKind":"real",
                             "discNumber":1,"position":4,"isAddition":false}],
             "membershipTotal":1,"membershipsTruncated":false,
             "listenerState":{"favorite":true,"rating":4,"disliked":false,"pinned":true}}
        """))
        val detail = api.track(origin, "token", "track-1")
        assertEquals("asset-1", detail.preferredAsset?.id)
        assertEquals("abc123", detail.preferredAsset?.digest)
        assertEquals("flac", detail.preferredAsset?.format)
        assertEquals(1, detail.credits.size)
        assertEquals("release-1", detail.memberships.first().releaseId)
        assertEquals(4, detail.listenerState?.rating)
        assertTrue(detail.listenerState?.pinned == true)
    }

    @Test fun `favorite mutations are idempotent put and delete`() = runTest {
        server.enqueue(json("""{"trackId":"track-1","favorite":true}"""))
        val added = api.setFavorite(origin, "token", "track-1")
        val put = server.takeRequest()
        assertEquals("PUT", put.method)
        assertEquals("/api/v1/tracks/track-1/favorite", put.path)
        assertTrue(added.favorite)

        server.enqueue(json("""{"trackId":"track-1","favorite":false}"""))
        val removed = api.clearFavorite(origin, "token", "track-1")
        val delete = server.takeRequest()
        assertEquals("DELETE", delete.method)
        assertEquals("/api/v1/tracks/track-1/favorite", delete.path)
        assertFalse(removed.favorite)
    }

    @Test fun `rating uses a body for set and delete for clear`() = runTest {
        server.enqueue(MockResponse().setResponseCode(204))
        api.setRating(origin, "token", "track-1", 4)
        val put = server.takeRequest()
        assertEquals("PUT", put.method)
        assertEquals("/api/v1/tracks/track-1/rating", put.path)
        assertTrue(put.body.readUtf8().contains("\"rating\":4"))

        server.enqueue(MockResponse().setResponseCode(204))
        api.clearRating(origin, "token", "track-1")
        assertEquals("DELETE", server.takeRequest().method)
    }

    @Test fun `play reporting posts one idempotent event body`() = runTest {
        server.enqueue(json("""
            {"eventId":"event-1","trackId":"track-1","qualification":"qualified",
             "recorded":true,"policyRevision":1}
        """, 201))
        val response = api.reportPlay(
            origin, "token",
            PlayRequestDto(
                eventId = "event-1", trackId = "track-1", playedMs = 42_000,
                completion = "completed", occurredAtMillis = 1_700_000_000_000,
            ),
        )
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/v1/plays", request.path)
        val body = request.body.readUtf8()
        assertTrue(body.contains("\"eventId\":\"event-1\""))
        assertTrue(body.contains("\"playedMs\":42000"))
        assertTrue(body.contains("\"completion\":\"completed\""))
        assertTrue(response.recorded)
        assertEquals("qualified", response.qualification)
    }

    @Test fun `401 and 403 are distinct exception types`() = runTest {
        server.enqueue(json("""{"error":{"code":"unauthenticated","message":"no"}}""", 401))
        var unauthorized = false
        try {
            api.releases(origin, "old", 25)
        } catch (error: UnauthorizedApiException) {
            unauthorized = true
        }
        assertTrue(unauthorized)

        server.enqueue(json("""{"error":{"code":"forbidden","message":"scope catalog.read is required"}}""", 403))
        var forbidden = false
        try {
            api.releases(origin, "token", 25)
        } catch (error: ForbiddenApiException) {
            forbidden = error.code == "forbidden"
        }
        assertTrue(forbidden)
    }

    @Test fun `errors are parsed from both the current and legacy envelopes`() = runTest {
        server.enqueue(json("""{"error":{"code":"invalid_cursor","message":"cursor is not valid"}}""", 400))
        var current: ApiException? = null
        try { api.releases(origin, "token", 25) } catch (error: ApiException) { current = error }
        assertEquals("invalid_cursor", current?.code)

        server.enqueue(json("""{"code":"legacy_code","message":"legacy","correlationId":"c-1"}""", 400))
        var legacy: ApiException? = null
        try { api.releases(origin, "token", 25) } catch (error: ApiException) { legacy = error }
        assertEquals("legacy_code", legacy?.code)
    }

    @Test fun `no browser-shaped headers are ever sent`() = runTest {
        server.enqueue(json("""{"items":[],"nextCursor":null}"""))
        api.releases(origin, "token", 25)
        assertNoBrowserHeaders(server.takeRequest())
    }

    @Test fun `stream url targets the authenticated byte endpoint with an optional asset`() {
        val plain = api.streamUrl(origin, "track-1")
        assertEquals("/api/v1/tracks/track-1/stream", plain.encodedPath)
        assertNull(plain.queryParameter("asset"))

        val pinned = api.streamUrl(origin, "track-1", "asset-1")
        assertEquals("/api/v1/tracks/track-1/stream", pinned.encodedPath)
        assertEquals("asset-1", pinned.queryParameter("asset"))
    }

    @Test fun `artwork url uses the public owner route`() {
        val artwork = api.artworkUrl(origin, "release", "release-1")
        assertEquals("/api/v1/artworks/release/release-1", artwork.encodedPath)
    }

    @Test fun `refresh uses the native session contract`() = runTest {
        server.enqueue(json("""
            {"accessToken":"rotated","tokenType":"Bearer","expiresAtMillis":1000,
             "rotateAtMillis":1000,"sessionExpiresAtMillis":9000,"accountId":"account-1"}
        """))
        val result = api.refreshSession(origin, "current")
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/v1/auth/refresh", request.path)
        assertTrue(request.body.readUtf8().contains("\"refreshToken\":\"current\""))
        assertTrue(result is SessionRefreshResult.Success)
        result as SessionRefreshResult.Success
        assertEquals("rotated", result.accessToken)
        assertEquals(1000, result.rotateAtMillis)
        assertEquals(9000, result.sessionExpiresAtMillis)
    }

    @Test fun `automation credential revocation uses the device-safe endpoint`() = runTest {
        server.enqueue(MockResponse().setResponseCode(204))
        api.revokeAutomationCredential(origin, "token")
        val request = server.takeRequest()
        assertEquals("DELETE", request.method)
        assertEquals("/api/v1/auth/automation-tokens/self", request.path)
        assertEquals("Bearer token", request.getHeader("Authorization"))
    }

    @Test fun `dislike and pin mutations use entity resources`() = runTest {
        server.enqueue(MockResponse().setResponseCode(204))
        api.setArtistDislike(origin, "token", "artist-1")
        var request = server.takeRequest()
        assertEquals("PUT", request.method)
        assertEquals("/api/v1/artists/artist-1/dislike", request.path)

        server.enqueue(MockResponse().setResponseCode(204))
        api.clearArtistDislike(origin, "token", "artist-1")
        assertEquals("DELETE", server.takeRequest().method)

        server.enqueue(json("""{"artistId":"artist-1","pinned":true}"""))
        assertTrue(api.setArtistPin(origin, "token", "artist-1").pinned)
        assertEquals("/api/v1/artists/artist-1/pin", server.takeRequest().path)

        server.enqueue(MockResponse().setResponseCode(204))
        api.setReleaseDislike(origin, "token", "release-1")
        assertEquals("/api/v1/releases/release-1/dislike", server.takeRequest().path)

        server.enqueue(json("""{"releaseId":"release-1","pinned":false}"""))
        assertFalse(api.clearReleasePin(origin, "token", "release-1").pinned)
        assertEquals("/api/v1/releases/release-1/pin", server.takeRequest().path)

        server.enqueue(MockResponse().setResponseCode(204))
        api.setTrackDislike(origin, "token", "track-1")
        assertEquals("/api/v1/tracks/track-1/dislike", server.takeRequest().path)

        server.enqueue(json("""{"trackId":"track-1","pinned":true}"""))
        assertTrue(api.setTrackPin(origin, "token", "track-1").pinned)
        assertEquals("/api/v1/tracks/track-1/pin", server.takeRequest().path)
    }

    @Test fun `artist and release favorites use their canonical entity routes`() = runTest {
        server.enqueue(json("""{"artistId":"artist-1","favorite":false}"""))
        val artist = api.artistFavorite(origin, "token", "artist-1")
        var request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/v1/artists/artist-1/favorite", request.path)
        assertEquals("Bearer token", request.getHeader("Authorization"))
        assertFalse(artist.favorite)
        assertNoBrowserHeaders(request)

        server.enqueue(json("""{"artistId":"artist-1","favorite":true}"""))
        api.setArtistFavorite(origin, "token", "artist-1")
        request = server.takeRequest()
        assertEquals("PUT", request.method)
        assertEquals("/api/v1/artists/artist-1/favorite", request.path)

        server.enqueue(json("""{"artistId":"artist-1","favorite":false}"""))
        api.clearArtistFavorite(origin, "token", "artist-1")
        request = server.takeRequest()
        assertEquals("DELETE", request.method)

        server.enqueue(json("""{"releaseId":"release-1","favorite":false}"""))
        val release = api.releaseFavorite(origin, "token", "release-1")
        request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/api/v1/releases/release-1/favorite", request.path)
        assertFalse(release.favorite)

        server.enqueue(json("""{"releaseId":"release-1","favorite":true}"""))
        api.setReleaseFavorite(origin, "token", "release-1")
        assertEquals("PUT", server.takeRequest().method)

        server.enqueue(json("""{"releaseId":"release-1","favorite":false}"""))
        api.clearReleaseFavorite(origin, "token", "release-1")
        assertEquals("DELETE", server.takeRequest().method)
    }

    @Test fun `artist and release ratings use a body and DELETE to clear`() = runTest {
        server.enqueue(MockResponse().setResponseCode(204))
        api.setArtistRating(origin, "token", "artist-1", 5)
        var request = server.takeRequest()
        assertEquals("PUT", request.method)
        assertEquals("/api/v1/artists/artist-1/rating", request.path)
        assertEquals("Bearer token", request.getHeader("Authorization"))
        assertTrue(request.body.readUtf8().contains("\"rating\":5"))

        server.enqueue(MockResponse().setResponseCode(204))
        api.clearArtistRating(origin, "token", "artist-1")
        request = server.takeRequest()
        assertEquals("DELETE", request.method)
        assertEquals("/api/v1/artists/artist-1/rating", request.path)

        server.enqueue(MockResponse().setResponseCode(204))
        api.setReleaseRating(origin, "token", "release-1", 2)
        request = server.takeRequest()
        assertEquals("PUT", request.method)
        assertEquals("/api/v1/releases/release-1/rating", request.path)
        assertTrue(request.body.readUtf8().contains("\"rating\":2"))

        server.enqueue(MockResponse().setResponseCode(204))
        api.clearReleaseRating(origin, "token", "release-1")
        request = server.takeRequest()
        assertEquals("DELETE", request.method)
        assertEquals("/api/v1/releases/release-1/rating", request.path)
    }

    @Test fun `rated and favorite artist lists use bounded cursors and rating filters`() = runTest {
        server.enqueue(json("""
            {"items":[{"id":"artist-1","name":"Aurora","rating":4,"ratedAtMillis":1}],
             "nextCursor":"artist-cursor-2"}
        """))
        val artists = api.ratedArtists(origin, "token", 25, "artist-cursor-1")
        var request = server.takeRequest()
        assertTrue(request.path!!.startsWith("/api/v1/ratings/artists?"))
        assertTrue(request.path!!.contains("limit=25"))
        assertTrue(request.path!!.contains("cursor=artist-cursor-1"))
        assertTrue(request.path!!.contains("minRating=1"))
        assertTrue(request.path!!.contains("maxRating=5"))
        assertEquals(4, artists.items.single().rating)
        assertEquals("artist-cursor-2", artists.nextCursor)

        server.enqueue(json("""
            {"items":[{"id":"release-1","title":"Northern Lights","mainArtist":"Aurora",
              "rating":3,"ratedAtMillis":2}],"nextCursor":null}
        """))
        val releases = api.ratedReleases(origin, "token", 25)
        request = server.takeRequest()
        assertTrue(request.path!!.startsWith("/api/v1/ratings/releases?"))
        assertTrue(request.path!!.contains("minRating=1"))
        assertEquals("Northern Lights", releases.items.single().title)
        assertNull(releases.nextCursor)

        server.enqueue(json("""{"items":[{"id":"artist-1","name":"Aurora"}],"nextCursor":null}"""))
        val favorites = api.favoriteArtists(origin, "token", 25)
        request = server.takeRequest()
        assertEquals("/api/v1/favorites/artists?limit=25", request.path)
        assertEquals("artist-1", favorites.items.single().id)
    }

    @Test fun `origin policy rejects cleartext remote and credential-bearing origins`() {
        assertTrue(OriginPolicy.normalize("http://music.example", allowInsecureLoopback = false).isFailure)
        assertTrue(OriginPolicy.normalize("https://user:pass@music.example", allowInsecureLoopback = false).isFailure)
        assertTrue(OriginPolicy.normalize("https://music.example/api/v1", allowInsecureLoopback = false).isFailure)
        val local = OriginPolicy.normalize("http://127.0.0.1:8080/", allowInsecureLoopback = true).getOrThrow()
        assertEquals("http://127.0.0.1:8080", local.id)
        assertEquals(
            "https://music.example.test/api/v1/albums",
            OriginPolicy.resolveSameOrigin(
                OriginPolicy.normalize("https://music.example.test/", false).getOrThrow(),
                "/api/v1/albums",
            ).toString(),
        )
        assertNull(
            OriginPolicy.resolveSameOrigin(
                OriginPolicy.normalize("https://music.example.test/", false).getOrThrow(),
                "https://evil.example/api/v1/albums",
            ),
        )
    }

    private fun assertNoBrowserHeaders(request: RecordedRequest) {
        assertNull(request.getHeader("Origin"))
        assertNull(request.getHeader("Sec-Fetch-Mode"))
        assertNull(request.getHeader("Sec-Fetch-Site"))
    }

    private fun json(body: String, status: Int = 200): MockResponse = MockResponse()
        .setResponseCode(status)
        .addHeader("Content-Type", "application/json")
        .setBody(body.trimIndent())
}
