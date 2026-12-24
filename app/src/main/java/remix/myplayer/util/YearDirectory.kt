package remix.myplayer.util

/** The whole folder path is the identity. Equal years on different volumes are independent. */
data class YearDirectory(val path: String, val year: Int) {
  val name: String get() = path.substringAfterLast('/')
}

private val volumeRoots = listOf("/storage/", "/mnt/media_rw/")
private val directoryYear = Regex("""(?<!\d)(?:19|20)\d{2}(?!\d)""")

/** Takes a local song path, never infers a year from the file name, tags or timestamps. */
fun yearDirectory(songPath: String): YearDirectory? {
  if (songPath.isBlank() || songPath.contains("://")) return null
  val path = songPath.replace('\\', '/')
  var end = path.lastIndexOf('/')
  while (end > 0) {
    val start = path.lastIndexOf('/', end - 1) + 1
    // Removable volumes can have a numeric UUID, e.g. /storage/2019-ABCD.
    if (volumeRoots.any { start == it.length && path.startsWith(it) }) break
    val year = directoryYear.find(path.substring(start, end))?.value?.toInt()
    if (year != null) return YearDirectory(path.substring(0, end), year)
    end = start - 1
  }
  return null
}
