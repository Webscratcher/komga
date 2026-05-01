package org.gotson.komga.infrastructure.mediacontainer.bca

import io.github.oshai.kotlinlogging.KotlinLogging
import org.gotson.komga.domain.model.MediaContainerEntry
import org.gotson.komga.domain.model.MediaType
import org.gotson.komga.domain.model.MediaUnsupportedException
import org.gotson.komga.infrastructure.image.ImageAnalyzer
import org.gotson.komga.infrastructure.mediacontainer.ContentDetector
import org.gotson.komga.infrastructure.mediacontainer.divina.DivinaExtractor
import org.springframework.stereotype.Service
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.fileSize

private val logger = KotlinLogging.logger {}

private const val BCA_MAGIC = 0x00414342
private const val HEADER_SIZE = 70
private const val INDEX_ENTRY_SIZE = 171

@Service
class BcaExtractor(
  private val contentDetector: ContentDetector,
  private val imageAnalyzer: ImageAnalyzer,
) : DivinaExtractor {

  override fun mediaTypes(): List<String> = listOf(MediaType.BCA.type)

  override fun getEntries(
    path: Path,
    analyzeDimensions: Boolean,
  ): List<MediaContainerEntry> {
    val fileSize = path.fileSize()
    val header = readHeader(path)

    validateHeader(header, fileSize)

    val indexEntries = readIndex(path, header.indexOffset, header.pageCount)

    val entries = indexEntries.map { entry ->
      try {
        Files.newInputStream(path).buffered().use { stream ->
          stream.skip(entry.dataOffset)
          val mediaType = contentDetector.detectMediaType(stream)
          val dimension =
            if (analyzeDimensions && contentDetector.isImage(mediaType)) {
              Files.newInputStream(path).buffered().use { dimStream ->
                dimStream.skip(entry.dataOffset)
                imageAnalyzer.getDimension(dimStream)
              }
            } else {
              null
            }
          MediaContainerEntry(
            name = entry.filename,
            mediaType = mediaType,
            dimension = dimension,
            fileSize = entry.dataSize.toLong(),
          )
        }
      } catch (e: Exception) {
        logger.warn(e) { "Could not analyze BCA entry: ${entry.filename}" }
        MediaContainerEntry(name = entry.filename, comment = e.message)
      }
    }

    return sortEntries(entries, indexEntries)
  }

  override fun getEntryStream(
    path: Path,
    entryName: String,
  ): ByteArray {
    val header = readHeader(path)
    val indexEntries = readIndex(path, header.indexOffset, header.pageCount)
    val entry = indexEntries.find { it.filename == entryName }
      ?: throw NoSuchElementException("Entry not found in BCA: $entryName")

    return Files.newInputStream(path).buffered().use { stream ->
      stream.skip(entry.dataOffset)
      stream.readNBytes(entry.dataSize)
    }
  }

  fun isBca(path: Path): Boolean =
    try {
      Files.newInputStream(path).buffered().use { stream ->
        val magic = ByteArray(4)
        stream.readNBytes(magic, 0, 4)
        ByteBuffer.wrap(magic).order(ByteOrder.LITTLE_ENDIAN).int == BCA_MAGIC
      }
    } catch (_: Exception) {
      false
    }

  private fun readHeader(path: Path): BcaHeader {
    Files.newInputStream(path).buffered().use { stream ->
      val bytes = stream.readNBytes(HEADER_SIZE)
      val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

      val magic = buf.int
      val versionMajor = buf.get().toInt() and 0xFF
      val versionMinor = buf.get().toInt() and 0xFF
      val flags = buf.short.toInt() and 0xFFFF
      val pageCount = buf.short.toInt() and 0xFFFF
      val totalFileSize = buf.int.toLong() and 0xFFFFFFFFL
      val metadataLength = buf.int.toLong() and 0xFFFFFFFFL
      val indexOffset = buf.int.toLong() and 0xFFFFFFFFL

      return BcaHeader(
        magic = magic,
        versionMajor = versionMajor,
        versionMinor = versionMinor,
        flags = flags,
        pageCount = pageCount,
        totalFileSize = totalFileSize,
        metadataLength = metadataLength,
        indexOffset = indexOffset,
      )
    }
  }

  private fun validateHeader(header: BcaHeader, actualFileSize: Long) {
    if (header.magic != BCA_MAGIC) {
      throw MediaUnsupportedException("Not a BCA file: invalid magic bytes", "ERR_1001")
    }
    if (header.versionMajor != 1) {
      throw MediaUnsupportedException("Unsupported BCA version: ${header.versionMajor}.${header.versionMinor}", "ERR_1001")
    }
    if (header.totalFileSize != actualFileSize) {
      throw MediaUnsupportedException("BCA file size mismatch: expected ${header.totalFileSize}, actual $actualFileSize", "ERR_1005")
    }
  }

  private fun readIndex(
    path: Path,
    indexOffset: Long,
    pageCount: Int,
  ): List<BcaIndexEntry> {
    val indexSize = pageCount * INDEX_ENTRY_SIZE
    val indexBytes = Files.newInputStream(path).buffered().use { stream ->
      stream.skip(indexOffset)
      stream.readNBytes(indexSize)
    }

    val entries = mutableListOf<BcaIndexEntry>()
    val buf = ByteBuffer.wrap(indexBytes).order(ByteOrder.LITTLE_ENDIAN)

    repeat(pageCount) {
      val dataOffset = buf.int.toLong() and 0xFFFFFFFFL
      val dataSize = buf.int
      val pageNumber = buf.short.toInt() and 0xFFFF
      val pageType = buf.get().toInt() and 0xFF

      val filenameBytes = ByteArray(128)
      buf.get(filenameBytes)
      val filename = readNullPaddedString(filenameBytes)

      val checksum = ByteArray(32)
      buf.get(checksum)

      entries.add(
        BcaIndexEntry(
          dataOffset = dataOffset,
          dataSize = dataSize,
          pageNumber = pageNumber,
          pageType = pageType,
          filename = filename,
          checksum = checksum,
        ),
      )
    }

    return entries
  }

  private fun sortEntries(
    entries: List<MediaContainerEntry>,
    indexEntries: List<BcaIndexEntry>,
  ): List<MediaContainerEntry> {
    val coverIndices = indexEntries.mapIndexedNotNull { i, e ->
      if (e.pageType == PAGE_TYPE_COVER) i else null
    }
    val storyIndices = indexEntries.mapIndexedNotNull { i, e ->
      if (e.pageType == PAGE_TYPE_STORY) i else null
    }
    val otherIndices = indexEntries.indices.filter { i ->
      indexEntries[i].pageType != PAGE_TYPE_COVER && indexEntries[i].pageType != PAGE_TYPE_STORY
    }

    val ordered = coverIndices + storyIndices + otherIndices
    return ordered.map { entries[it] }
  }

  private fun readNullPaddedString(bytes: ByteArray): String {
    val end = bytes.indexOfFirst { it == 0.toByte() }.let { if (it < 0) bytes.size else it }
    return String(bytes, 0, end, Charsets.UTF_8)
  }

  companion object {
    const val PAGE_TYPE_COVER = 0x00
    const val PAGE_TYPE_STORY = 0x01
  }
}

private data class BcaHeader(
  val magic: Int,
  val versionMajor: Int,
  val versionMinor: Int,
  val flags: Int,
  val pageCount: Int,
  val totalFileSize: Long,
  val metadataLength: Long,
  val indexOffset: Long,
)

private data class BcaIndexEntry(
  val dataOffset: Long,
  val dataSize: Int,
  val pageNumber: Int,
  val pageType: Int,
  val filename: String,
  val checksum: ByteArray,
) {
  override fun equals(other: Any?): Boolean = this === other
  override fun hashCode(): Int = System.identityHashCode(this)
}
