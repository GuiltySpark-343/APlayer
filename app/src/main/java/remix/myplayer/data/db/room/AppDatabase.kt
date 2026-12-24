package remix.myplayer.data.db.room

import android.content.Context
import android.content.Intent
import androidx.core.content.edit
import androidx.room.Database
import androidx.room.InvalidationTracker
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import remix.myplayer.data.db.DbMigrations.insertPresetTags
import remix.myplayer.data.db.DbMigrations.migration10to11
import remix.myplayer.data.db.DbMigrations.migration11to12
import remix.myplayer.data.db.DbMigrations.migration12to13
import remix.myplayer.data.db.DbMigrations.migration13to14
import remix.myplayer.data.db.DbMigrations.migration14to15
import remix.myplayer.data.db.DbMigrations.migration3to4
import remix.myplayer.data.db.DbMigrations.migration4to5
import remix.myplayer.data.db.DbMigrations.migration5to6
import remix.myplayer.data.db.DbMigrations.migration6to7
import remix.myplayer.data.db.DbMigrations.migration7to8
import remix.myplayer.data.db.DbMigrations.migration8to9
import remix.myplayer.data.db.DbMigrations.migration9to10
import remix.myplayer.data.db.room.dao.AlbumColorDao
import remix.myplayer.data.db.room.dao.HistoryDao
import remix.myplayer.data.db.room.dao.MetaDataCacheDao
import remix.myplayer.data.db.room.dao.PlayEventDao
import remix.myplayer.data.db.room.dao.PlayListDao
import remix.myplayer.data.db.room.dao.PlayQueueDao
import remix.myplayer.data.db.room.dao.ReportOverrideDao
import remix.myplayer.data.db.room.dao.SmbDao
import remix.myplayer.data.db.room.dao.TagDao
import remix.myplayer.data.db.room.dao.WebDavDao
import remix.myplayer.data.db.room.entity.AlbumColor
import remix.myplayer.data.db.room.entity.History
import remix.myplayer.data.db.room.entity.MetaDataCache
import remix.myplayer.data.db.room.entity.PlayEvent
import remix.myplayer.data.db.room.entity.PlayList
import remix.myplayer.data.db.room.entity.PlayQueue
import remix.myplayer.data.db.room.entity.ReportOverride
import remix.myplayer.data.db.room.entity.Smb
import remix.myplayer.data.db.room.entity.SongTag
import remix.myplayer.data.db.room.entity.TagDef
import remix.myplayer.data.db.room.entity.WebDav
import remix.myplayer.data.prefs.PrefKeys
import remix.myplayer.service.MusicService
import remix.myplayer.ui.activity.base.BaseMusicActivity.Companion.EXTRA_PLAYLIST
import remix.myplayer.util.Util.sendLocalBroadcast
import timber.log.Timber

/**
 * Created by remix on 2019/1/12
 */
@Database(
  entities = [
    PlayList::class,
    PlayQueue::class,
    History::class,
    WebDav::class,
    Smb::class,
    MetaDataCache::class,
    PlayEvent::class,
    AlbumColor::class,
    ReportOverride::class,
    TagDef::class,
    SongTag::class
  ], version = AppDatabase.VERSION, exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {

  abstract fun playListDao(): PlayListDao

  abstract fun playQueueDao(): PlayQueueDao

  abstract fun historyDao(): HistoryDao

  abstract fun playEventDao(): PlayEventDao

  abstract fun webDavDao(): WebDavDao

  abstract fun smbDao(): SmbDao

  abstract fun metaDataCacheDao(): MetaDataCacheDao

  abstract fun albumColorDao(): AlbumColorDao

  abstract fun reportOverrideDao(): ReportOverrideDao

  abstract fun tagDao(): TagDao

  companion object {

    const val VERSION = 15

    @Volatile
    private var INSTANCE: AppDatabase? = null

    @JvmStatic
    fun getInstance(context: Context): AppDatabase =
      INSTANCE ?: synchronized(this) {
        INSTANCE ?: buildDatabase(context).also { INSTANCE = it }
      }

    internal fun buildDatabase(context: Context): AppDatabase {
      val migration1to3 = object : Migration(1, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
        }

      }

      val database =
        Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "aplayer.db")
          .addMigrations(migration1to3)
          .addMigrations(migration3to4)
          .addMigrations(migration4to5)
          .addMigrations(migration5to6)
          .addMigrations(migration6to7)
          .addMigrations(migration7to8)
          .addMigrations(migration8to9)
          .addMigrations(migration9to10)
          .addMigrations(migration10to11)
          .addMigrations(migration11to12)
          .addMigrations(migration12to13)
          .addMigrations(migration13to14)
          .addMigrations(migration14to15)
          .addCallback(TagPresetInitializer(context.applicationContext))
          .build()
      database.invalidationTracker.addObserver(object :
        InvalidationTracker.Observer(PlayList.TABLE_NAME, PlayQueue.TABLE_NAME) {
        override fun onInvalidated(tables: Set<String>) {
          Timber.v("onInvalidated: $tables")
          if (tables.contains(PlayList.TABLE_NAME)) {
            sendLocalBroadcast(
              Intent(MusicService.PLAYLIST_CHANGE)
                .putExtra(EXTRA_PLAYLIST, PlayList.TABLE_NAME)
            )
          } else if (tables.contains(PlayQueue.TABLE_NAME)) {
            sendLocalBroadcast(
              Intent(MusicService.PLAYLIST_CHANGE)
                .putExtra(EXTRA_PLAYLIST, PlayQueue.TABLE_NAME)
            )
          }
        }
      })
      return database
    }

  }
}

private class TagPresetInitializer(private val context: Context) : RoomDatabase.Callback() {
  override fun onCreate(db: SupportSQLiteDatabase) {
    insertPresetTags(db)
  }

  override fun onOpen(db: SupportSQLiteDatabase) {
    // 旧版直接新建的数据库没经过 12 → 13 迁移。只检查一次，避免把用户删除的标签加回来。
    val prefs = context.getSharedPreferences(PrefKeys.Setting.NAME, Context.MODE_PRIVATE)
    if (prefs.getBoolean(PrefKeys.Setting.TAG_PRESETS_CHECKED, false)) return

    val hasPresets = db.query("SELECT 1 FROM tags WHERE isPreset = 1 LIMIT 1")
      .use { it.moveToFirst() }
    if (!hasPresets) {
      db.beginTransaction()
      try {
        insertPresetTags(db)
        db.setTransactionSuccessful()
      } finally {
        db.endTransaction()
      }
    }
    prefs.edit { putBoolean(PrefKeys.Setting.TAG_PRESETS_CHECKED, true) }
  }
}
