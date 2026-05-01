package org.gotson.komga.infrastructure.metadata.bca

import java.nio.ByteBuffer
import java.nio.ByteOrder

object BcaMetadataParser {

  fun parse(metadataBytes: ByteArray): BcaMetadata {
    val buf = ByteBuffer.wrap(metadataBytes).order(ByteOrder.LITTLE_ENDIAN)

    val titleOriginal = readString(buf, 256)
    val titleRomanized = readString(buf, 256)
    val seriesOriginal = readString(buf, 256)
    val seriesRomanized = readString(buf, 256)
    val publisherOriginal = readString(buf, 128)
    val publisherRomanized = readString(buf, 128)

    val volume = buf.short.toInt() and 0xFFFF
    val issueNumber = buf.short.toInt() and 0xFFFF
    val language = readString(buf, 3)
    val readingDirection = buf.get().toInt() and 0xFF
    val ageRating = buf.get().toInt() and 0xFF
    val pubYear = buf.short.toInt() and 0xFFFF
    val pubMonth = buf.get().toInt() and 0xFF
    val pubDay = buf.get().toInt() and 0xFF

    val authors = readPeople(buf)
    val artists = readPeople(buf)
    val pencillers = readPeople(buf)
    val inkers = readPeople(buf)
    val colorists = readPeople(buf)
    val letterers = readPeople(buf)
    val translators = readPeople(buf)
    val editors = readPeople(buf)

    val genres = readStringList(buf, 64)
    val tags = readStringList(buf, 64)

    return BcaMetadata(
      titleOriginal = titleOriginal,
      titleRomanized = titleRomanized,
      seriesOriginal = seriesOriginal,
      seriesRomanized = seriesRomanized,
      publisherOriginal = publisherOriginal,
      publisherRomanized = publisherRomanized,
      volume = volume,
      issueNumber = issueNumber,
      language = language,
      readingDirection = readingDirection,
      ageRating = ageRating,
      pubYear = pubYear,
      pubMonth = pubMonth,
      pubDay = pubDay,
      authors = authors,
      artists = artists,
      pencillers = pencillers,
      inkers = inkers,
      colorists = colorists,
      letterers = letterers,
      translators = translators,
      editors = editors,
      genres = genres,
      tags = tags,
    )
  }

  private fun readString(buf: ByteBuffer, length: Int): String {
    val bytes = ByteArray(length)
    buf.get(bytes)
    val end = bytes.indexOfFirst { it == 0.toByte() }.let { if (it < 0) length else it }
    return String(bytes, 0, end, Charsets.UTF_8)
  }

  private fun readPeople(buf: ByteBuffer): List<BcaPerson> {
    val count = buf.get().toInt() and 0xFF
    return (0 until count).map {
      val nameOriginal = readString(buf, 128)
      val nameRomanized = readString(buf, 128)
      BcaPerson(nameOriginal = nameOriginal, nameRomanized = nameRomanized)
    }
  }

  private fun readStringList(buf: ByteBuffer, maxEntries: Int): List<String> {
    val count = buf.get().toInt() and 0xFF
    return (0 until count).map {
      readString(buf, 64)
    }
  }
}
