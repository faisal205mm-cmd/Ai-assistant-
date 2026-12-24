package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertTrue("Expected non-blank app_name", appName.isNotBlank())
  }

  @Test
  fun `youtubeResultParser parses initialData json and ranks best video`() {
    val fakeInitialData = """
      {
        "contents": [
          {
            "videoRenderer": {
              "videoId": "vid111111",
              "title": { "runs": [ { "text": "Random Funny Cat Clip" } ] },
              "ownerText": { "runs": [ { "text": "Cats TV" } ] },
              "viewCountText": { "simpleText": "5,000,000 views" },
              "lengthText": { "simpleText": "1:12" }
            }
          },
          {
            "videoRenderer": {
              "videoId": "vid222222",
              "title": { "runs": [ { "text": "Python Tutorial for Beginners Bangla" } ] },
              "ownerText": { "runs": [ { "text": "Code Bangla" } ] },
              "viewCountText": { "simpleText": "320K views" },
              "lengthText": { "simpleText": "45:20" }
            }
          }
        ]
      }
    """.trimIndent()

    val parsed = com.example.tools.YouTubeResultParser.parseInitialDataJson(fakeInitialData)
    assertEquals(2, parsed.size)
    val ranked = com.example.tools.YouTubeResultParser.rankBestVideos("Python tutorial Bangla", parsed)
    assertEquals("vid222222", ranked.first().videoId)
  }
}
