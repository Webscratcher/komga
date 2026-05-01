package org.gotson.komga.infrastructure.metadata.bca

data class BcaMetadata(
  val titleOriginal: String,
  val titleRomanized: String,
  val seriesOriginal: String,
  val seriesRomanized: String,
  val publisherOriginal: String,
  val publisherRomanized: String,
  val volume: Int,
  val issueNumber: Int,
  val language: String,
  val readingDirection: Int,
  val ageRating: Int,
  val pubYear: Int,
  val pubMonth: Int,
  val pubDay: Int,
  val authors: List<BcaPerson>,
  val artists: List<BcaPerson>,
  val pencillers: List<BcaPerson>,
  val inkers: List<BcaPerson>,
  val colorists: List<BcaPerson>,
  val letterers: List<BcaPerson>,
  val translators: List<BcaPerson>,
  val editors: List<BcaPerson>,
  val genres: List<String>,
  val tags: List<String>,
)

data class BcaPerson(
  val nameOriginal: String,
  val nameRomanized: String,
)

enum class BcaReadingDirection(val value: Int) {
  LEFT_TO_RIGHT(0x00),
  RIGHT_TO_LEFT(0x01),
  VERTICAL(0x02),
  ;

  companion object {
    fun fromValue(value: Int): BcaReadingDirection? =
      entries.firstOrNull { it.value == value }
  }
}

enum class BcaAgeRating(val value: Int) {
  UNKNOWN(0x00),
  EVERYONE(0x01),
  TEEN(0x02),
  MATURE(0x03),
  ADULTS_ONLY(0x04),
  ;

  companion object {
    fun fromValue(value: Int): BcaAgeRating? =
      entries.firstOrNull { it.value == value }
  }
}
