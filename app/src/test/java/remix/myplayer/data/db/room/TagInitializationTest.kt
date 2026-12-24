package remix.myplayer.data.db.room

import androidx.room.Room
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import remix.myplayer.ReportTest
import remix.myplayer.data.db.room.entity.History
import remix.myplayer.data.db.room.entity.SongTag
import remix.myplayer.data.db.room.entity.TagDef
import java.util.Calendar

class TagInitializationTest : ReportTest() {
  private val context = RuntimeEnvironment.getApplication()

  private suspend fun withDatabase(
    db: AppDatabase = AppDatabase.buildDatabase(context),
    block: suspend (AppDatabase) -> Unit
  ) {
    try {
      block(db)
    } finally {
      db.close()
    }
  }

  @Test
  fun newDatabaseHasPresetsOnFirstUse() = runBlocking {
    withDatabase { db ->
      assertEquals(34, db.tagDao().countPreset())
      assertEquals(34, db.tagDao().countDistinctTagIds())
      assertEquals(TagDef.KIND_SCALE, db.tagDao().tagById("mood.valence")?.kind)
    }
  }

  @Test
  fun repairsUnseededDatabaseWithoutChangingHistoryOrCustomTags() = runBlocking {
    val tag = TagDef(1, "user.mine", "Mine", category = "CONTEXT", kind = "BOOLEAN")
    val relation = SongTag("song", tag.tagId, updatedAt = 20)
    val history = History(1, 42, 7, 200)
    val first = event("song").copy(id = 17)
    val second = event("earlier").copy(id = 19, year = 2023)
    // Use the original Room schema without the app's initialization callback.
    withDatabase(Room.databaseBuilder(context, AppDatabase::class.java, "aplayer.db").build()) { old ->
      old.playEventDao().insert(first)
      old.playEventDao().insert(second)
      old.historyDao().insertHistory(history)
      old.tagDao().insertTag(tag)
      old.tagDao().upsertSongTag(relation)
    }

    repeat(2) {
      withDatabase { db ->
        assertEquals(listOf(first), db.playEventDao().selectByYear(2024))
        assertEquals(listOf(second), db.playEventDao().selectByYear(2023))
        assertEquals(history, db.historyDao().selectByAudioId(42))
        assertEquals(tag, db.tagDao().tagById(tag.tagId))
        assertEquals(listOf(relation), db.tagDao().tagsOf("song"))
        assertEquals(34, db.tagDao().countPreset())
        assertEquals(35, db.tagDao().countAll())
      }
    }
  }

  @Test
  fun presetRepairDoesNotReplaceAnExistingCustomDefinition() = runBlocking {
    val custom = TagDef(15, "ctx.home", "My own label", category = "CONTEXT", kind = "BOOLEAN")
    withDatabase(Room.databaseBuilder(context, AppDatabase::class.java, "aplayer.db").build()) { old ->
      old.tagDao().insertTag(custom)
    }
    withDatabase { db ->
      assertEquals(custom, db.tagDao().tagById(custom.tagId))
      assertEquals(33, db.tagDao().countPreset())
      assertEquals(34, db.tagDao().countAll())
    }
  }

  @Test
  fun v12UpgradeKeepsPlaybackAndRecentHistory() = checkUpgrade(12, hasTagTables = false)

  @Test
  fun v14UpgradeKeepsPlaybackAndRecentHistory() = checkUpgrade(14, hasTagTables = true)

  @Test
  fun v14FromBeforeTagMergeKeepsPlaybackAndRecentHistory() = checkUpgrade(14, hasTagTables = false)

  private fun checkUpgrade(version: Int, hasTagTables: Boolean) = runBlocking {
    val started = Calendar.getInstance().apply {
      clear()
      set(2024, Calendar.JANUARY, 1, 12, 0)
    }.timeInMillis
    val original = event("old-song", listened = 184_000).copy(
      id = 13, completed = true, startedAt = started, endedAt = started + 184_000
    )
    val recent = History(7, 42, 18, 300)
    // v12 and the build of v14 before the tag merge lack both tag tables.
    // Only remove the two empty tables from the newly created Robolectric fixture.
    withDatabase(Room.databaseBuilder(context, AppDatabase::class.java, "aplayer.db").build()) { old ->
      old.playEventDao().insert(original)
      old.historyDao().insertHistory(recent)
    }
    context.openOrCreateDatabase("aplayer.db", 0, null).use {
      if (!hasTagTables) {
        it.execSQL("DROP TABLE song_tags")
        it.execSQL("DROP TABLE tags")
      }
      it.version = version
    }

    withDatabase { db ->
      assertEquals(listOf(original), db.playEventDao().selectByYear(2024))
      assertEquals(recent, db.historyDao().selectByAudioId(42))
      assertEquals(34, db.tagDao().countPreset())
      assertEquals(0, db.tagDao().countActive())
    }
  }

  @Test
  fun removingEveryPresetAfterInitializationIsRespected() = runBlocking {
    withDatabase { db ->
      val tags = db.tagDao().allTags()
      assertEquals(34, tags.size)
      tags.forEach { db.tagDao().deleteTag(it.tagId) }
    }
    withDatabase { db ->
      assertEquals(0, db.tagDao().countPreset())
    }
  }

  @Test
  fun reopeningDoesNotResetEditedOrDeletedPresets() = runBlocking {
    withDatabase { db ->
      db.tagDao().renameTag("ctx.home", "My home", 123)
      db.tagDao().deleteTag("ctx.commute")
    }
    withDatabase { db ->
      assertEquals("My home", db.tagDao().tagById("ctx.home")?.name)
      assertNull(db.tagDao().tagById("ctx.commute"))
      assertEquals(33, db.tagDao().countPreset())
    }
  }
}
