package org.gotson.komga.infrastructure.metadata.bca

import com.ibm.icu.util.ULocale
import io.github.oshai.kotlinlogging.KotlinLogging
import org.gotson.komga.domain.model.Author
import org.gotson.komga.domain.model.BCP47TagValidator
import org.gotson.komga.domain.model.BookMetadataPatch
import org.gotson.komga.domain.model.BookMetadataPatchCapability
import org.gotson.komga.domain.model.BookWithMedia
import org.gotson.komga.domain.model.Library
import org.gotson.komga.domain.model.MediaType
import org.gotson.komga.domain.model.MetadataPatchTarget
import org.gotson.komga.domain.model.SeriesMetadata
import org.gotson.komga.domain.model.SeriesMetadataPatch
import org.gotson.komga.infrastructure.metadata.BookMetadataProvider
import org.gotson.komga.infrastructure.metadata.SeriesMetadataFromBookProvider
import org.gotson.komga.infrastructure.metadata.comicrack.computeSeriesFromSeriesAndVolume
import org.springframework.stereotype.Service
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.time.LocalDate

private val logger = KotlinLogging.logger {}

private const val BCA_MAGIC = 0x00414342
private const val HEADER_SIZE = 70

@Service
class BcaMetadataProvider :
  BookMetadataProvider,
  SeriesMetadataFromBookProvider {

  override val capabilities =
    setOf(
      BookMetadataPatchCapability.TITLE,
      BookMetadataPatchCapability.NUMBER,
      BookMetadataPatchCapability.NUMBER_SORT,
      BookMetadataPatchCapability.RELEASE_DATE,
      BookMetadataPatchCapability.AUTHORS,
      BookMetadataPatchCapability.TAGS,
    )

  override fun getBookMetadataFromBook(book: BookWithMedia): BookMetadataPatch? {
    if (book.media.mediaType != MediaType.BCA.type) return null
    val metadata = readBcaMetadata(book.book.path) ?: return null

    val authors = mutableListOf<Author>()
    metadata.authors.mapTo(authors) { it.toAuthor("writer") }
    metadata.artists.mapTo(authors) { it.toAuthor("penciller") }
    metadata.pencillers.mapTo(authors) { it.toAuthor("penciller") }
    metadata.inkers.mapTo(authors) { it.toAuthor("inker") }
    metadata.colorists.mapTo(authors) { it.toAuthor("colorist") }
    metadata.letterers.mapTo(authors) { it.toAuthor("letterer") }
    metadata.translators.mapTo(authors) { it.toAuthor("translator") }
    metadata.editors.mapTo(authors) { it.toAuthor("editor") }

    val releaseDate =
      if (metadata.pubYear > 0) {
        try {
          LocalDate.of(
            metadata.pubYear,
            if (metadata.pubMonth > 0) metadata.pubMonth else 1,
            if (metadata.pubDay > 0) metadata.pubDay else 1,
          )
        } catch (_: Exception) {
          null
        }
      } else {
        null
      }

    val number = if (metadata.issueNumber > 0) metadata.issueNumber.toString() else null

    return BookMetadataPatch(
      title = metadata.titleOriginal.ifBlank { null } ?: metadata.titleRomanized.ifBlank { null },
      number = number,
      numberSort = number?.toFloatOrNull(),
      releaseDate = releaseDate,
      authors = authors.ifEmpty { null },
      tags = metadata.tags.filter { it.isNotBlank() }.toSet().ifEmpty { null },
    )
  }

  override val supportsAppendVolume = true

  override fun getSeriesMetadataFromBook(
    book: BookWithMedia,
    appendVolumeToTitle: Boolean,
  ): SeriesMetadataPatch? {
    if (book.media.mediaType != MediaType.BCA.type) return null
    val metadata = readBcaMetadata(book.book.path) ?: return null

    val series = if (appendVolumeToTitle) {
      computeSeriesFromSeriesAndVolume(
        metadata.seriesOriginal.ifBlank { null } ?: metadata.seriesRomanized.ifBlank { null },
        if (metadata.volume > 0) metadata.volume else null,
      )
    } else {
      metadata.seriesOriginal.ifBlank { null } ?: metadata.seriesRomanized.ifBlank { null }
    }

    val readingDirection =
      BcaReadingDirection.fromValue(metadata.readingDirection)?.let {
        when (it) {
          BcaReadingDirection.LEFT_TO_RIGHT -> SeriesMetadata.ReadingDirection.LEFT_TO_RIGHT
          BcaReadingDirection.RIGHT_TO_LEFT -> SeriesMetadata.ReadingDirection.RIGHT_TO_LEFT
          BcaReadingDirection.VERTICAL -> SeriesMetadata.ReadingDirection.VERTICAL
        }
      }

    val ageRating =
      BcaAgeRating.fromValue(metadata.ageRating)?.let {
        when (it) {
          BcaAgeRating.EVERYONE -> 1
          BcaAgeRating.TEEN -> 13
          BcaAgeRating.MATURE -> 17
          BcaAgeRating.ADULTS_ONLY -> 18
          BcaAgeRating.UNKNOWN -> null
        }
      }

    val language = iso639toBcp47(metadata.language)

    return SeriesMetadataPatch(
      title = series,
      titleSort = series,
      status = null,
      summary = null,
      readingDirection = readingDirection,
      publisher = metadata.publisherOriginal.ifBlank { null } ?: metadata.publisherRomanized.ifBlank { null },
      ageRating = ageRating,
      language = language,
      genres = metadata.genres.filter { it.isNotBlank() }.toSet().ifEmpty { null },
      totalBookCount = null,
      collections = emptySet(),
    )
  }

  override fun shouldLibraryHandlePatch(
    library: Library,
    target: MetadataPatchTarget,
  ): Boolean =
    when (target) {
      MetadataPatchTarget.BOOK -> library.importComicInfoBook
      MetadataPatchTarget.SERIES -> library.importComicInfoSeries
      else -> false
    }

  private fun readBcaMetadata(path: java.nio.file.Path): BcaMetadata? {
    try {
      Files.newInputStream(path).buffered().use { stream ->
        val headerBytes = stream.readNBytes(HEADER_SIZE)
        val buf = ByteBuffer.wrap(headerBytes).order(ByteOrder.LITTLE_ENDIAN)

        val magic = buf.int
        if (magic != BCA_MAGIC) return null

        buf.position(12)
        val metadataLength = buf.int.toLong() and 0xFFFFFFFFL

        val metadataBytes = stream.readNBytes(metadataLength.toInt())
        return BcaMetadataParser.parse(metadataBytes)
      }
    } catch (e: Exception) {
      logger.error(e) { "Error while reading BCA metadata from: $path" }
      return null
    }
  }

  private fun iso639toBcp47(iso639: String): String? {
    if (iso639.isBlank()) return null
    return try {
      val locale = ULocale(iso639)
      val tag = locale.toLanguageTag()
      if (BCP47TagValidator.isValid(tag)) BCP47TagValidator.normalize(tag) else null
    } catch (_: Exception) {
      null
    }
  }

  private fun BcaPerson.toAuthor(role: String): Author =
    Author(nameOriginal.ifBlank { nameRomanized }, role)
}
