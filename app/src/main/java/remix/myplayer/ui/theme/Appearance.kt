package remix.myplayer.ui.theme

import androidx.annotation.StringRes
import remix.myplayer.R

/** IDs are part of the preference format. They are independent of labels, ordinals and enum names. */
interface AppearanceOption {
  val id: String
  @get:StringRes val labelRes: Int
}

enum class Skin(
  override val id: String,
  @get:StringRes override val labelRes: Int,
  val player: PlayerLook,
  val prefersDark: Boolean = false
) : AppearanceOption {
  CLASSIC("classic", R.string.skin_classic, PlayerLook.COVER),
  FLOW("flow", R.string.skin_flow, PlayerLook.COVER, true),
  RECORD("record", R.string.skin_record, PlayerLook.VINYL),
  MEMO("memo", R.string.skin_memo, PlayerLook.INSTANT, true),
  WHITE("white", R.string.skin_white, PlayerLook.PRINT),
  PULSE("pulse", R.string.skin_pulse, PlayerLook.WAVE, true),
  MIST("mist", R.string.skin_mist, PlayerLook.MOON),
  POP("pop", R.string.skin_pop, PlayerLook.STICKER)
}

enum class PlayerLook(override val id: String, @get:StringRes override val labelRes: Int) : AppearanceOption {
  AUTO("auto", R.string.look_auto),
  COVER("cover", R.string.look_cover),
  VINYL("vinyl", R.string.look_vinyl),
  INSTANT("instant", R.string.look_instant),
  PRINT("print", R.string.look_print),
  WAVE("wave", R.string.look_wave),
  MOON("moon", R.string.look_moon),
  STICKER("sticker", R.string.look_sticker),
  TAPE("tape", R.string.look_tape)
}

enum class VinylMaterial(override val id: String, @get:StringRes override val labelRes: Int) : AppearanceOption {
  BLACK("black", R.string.vinyl_black),
  AMBER("amber", R.string.vinyl_amber),
  SEA_SALT("sea_salt", R.string.vinyl_sea_salt),
  SUNSET("sunset", R.string.vinyl_sunset)
}

enum class PhotoStyle(override val id: String, @get:StringRes override val labelRes: Int) : AppearanceOption {
  YEAR("year", R.string.photo_year),
  STAMP("stamp", R.string.photo_stamp),
  STICKER("sticker", R.string.photo_sticker)
}

enum class CoverStyle(override val id: String, @get:StringRes override val labelRes: Int) : AppearanceOption {
  ORIGINAL("original", R.string.cover_original),
  SOFT("soft", R.string.cover_soft),
  WIDE("wide", R.string.cover_wide)
}

enum class AppearanceMode(override val id: String, @get:StringRes override val labelRes: Int) : AppearanceOption {
  RECOMMENDED("recommended", R.string.appearance_recommended),
  LIGHT("light", R.string.appearance_light),
  DARK("dark", R.string.appearance_dark),
  SYSTEM("system", R.string.follow_system)
}

data class Appearance(
  val skin: Skin = Skin.CLASSIC,
  val player: PlayerLook = PlayerLook.AUTO,
  val vinyl: VinylMaterial = VinylMaterial.BLACK,
  val photo: PhotoStyle = PhotoStyle.YEAR,
  val cover: CoverStyle = CoverStyle.ORIGINAL,
  val motion: Boolean = true,
  val mode: AppearanceMode = AppearanceMode.RECOMMENDED
) {
  val resolvedPlayer: PlayerLook get() = if (player == PlayerLook.AUTO) skin.player else player
  val isClassicPlayer: Boolean get() = skin == Skin.CLASSIC && player == PlayerLook.AUTO

  // Keep saved decorations for the next time that player is selected. Respect reduced motion.
  fun restoreClassic() = copy(skin = Skin.CLASSIC, player = PlayerLook.AUTO, mode = AppearanceMode.RECOMMENDED)
}
