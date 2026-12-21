package com.kana.meta.scalacore.discovery

import com.kana.meta.scalacore.common.{DomainTypes, SoaGuards}
import DomainTypes.{GalleryId, PageCount}

/*
 * Closed language ADT matching com.kana.meta.core.model.Language ordinals:
 * 0=English, 1=Chinese, 2=Japanese, 3=All, 4=Unknown.
 */
enum GalleryLanguage(val ordinalCode: Int) derives CanEqual:
  case English extends GalleryLanguage(0)
  case Chinese extends GalleryLanguage(1)
  case Japanese extends GalleryLanguage(2)
  case All extends GalleryLanguage(3)
  case Unknown extends GalleryLanguage(4)

object GalleryLanguage:
  def fromOrdinalSafe(ord: Int): GalleryLanguage = ord match
    case 0 => English
    case 1 => Chinese
    case 2 => Japanese
    case 3 => All
    case _ => Unknown

/*
 * Immutable Struct-of-Arrays (SoA) batch wrapping flat parallel JVM arrays
 * via IArray.unsafeFromArray with strict requireLength validation at facade
 * entry. Eliminates per-tag boxed callback crossings between Kotlin and Scala.
 */
final class GalleryBatch private (
    val count: Int,
    val ids: IArray[Int],
    val folderPaths: IArray[String],
    val langOrdinals: IArray[Byte],
    val pageCounts: IArray[Int],
    val isLocalFlags: IArray[Boolean],
    val titleJp: IArray[String],
    val titlePretty: IArray[String],
    val titleEn: IArray[String],
    val fallbackTitle: IArray[String],
    val tagOffsets: IArray[Int],
    val tagIds: IArray[Int],
    val tagTypeIds: IArray[Byte],
    val tagNames: IArray[String],
    val tagResolvedCounts: IArray[Int],
    val rawTagOffsets: IArray[Int],
    val rawTagIds: IArray[Int]
):
  inline def galleryIdAt(idx: Int): GalleryId = GalleryId(ids(idx))
  inline def folderPathAt(idx: Int): String = folderPaths(idx)
  inline def languageAt(idx: Int): GalleryLanguage = GalleryLanguage.fromOrdinalSafe(langOrdinals(idx).toInt)
  inline def pageCountAt(idx: Int): PageCount = PageCount(pageCounts(idx))
  inline def isLocalAt(idx: Int): Boolean = isLocalFlags(idx)
  inline def tagStart(idx: Int): Int = tagOffsets(idx)
  inline def tagEnd(idx: Int): Int = tagOffsets(idx + 1)
  inline def rawTagStart(idx: Int): Int = rawTagOffsets(idx)
  inline def rawTagEnd(idx: Int): Int = rawTagOffsets(idx + 1)

object GalleryBatch:
  private inline def requireNonNull(name: String, ref: AnyRef): Unit =
    if ref == null then
      throw new IllegalArgumentException(s"SoA array '$name' must not be null")

  private def validateMonotonicOffsets(name: String, offsets: Array[Int], count: Int, backingLen: Int): Unit =
    if count == 0 then
      if offsets(0) < 0 || offsets(0) > backingLen then
        throw new IllegalArgumentException(s"SoA $name(0)=${offsets(0)} out of bounds [0, $backingLen]")
    else
      var prev = offsets(0)
      if prev < 0 || prev > backingLen then
        throw new IllegalArgumentException(s"SoA $name(0)=$prev out of bounds [0, $backingLen]")
      var i = 1
      while i <= count do
        val cur = offsets(i)
        if cur < prev || cur > backingLen then
          throw new IllegalArgumentException(s"SoA $name($i)=$cur invalid (prev=$prev, len=$backingLen)")
        prev = cur
        i += 1

  def wrapValidated(
      ids: Array[Int],
      folderPaths: Array[String],
      langOrdinals: Array[Byte],
      pageCounts: Array[Int],
      isLocalFlags: Array[Boolean],
      titleJp: Array[String],
      titlePretty: Array[String],
      titleEn: Array[String],
      fallbackTitle: Array[String],
      tagOffsets: Array[Int],
      tagIds: Array[Int],
      tagTypeIds: Array[Byte],
      tagNames: Array[String],
      tagResolvedCounts: Array[Int],
      rawTagOffsets: Array[Int],
      rawTagIds: Array[Int]
  ): GalleryBatch =
    requireNonNull("ids", ids)
    requireNonNull("folderPaths", folderPaths)
    requireNonNull("langOrdinals", langOrdinals)
    requireNonNull("pageCounts", pageCounts)
    requireNonNull("isLocalFlags", isLocalFlags)
    requireNonNull("titleJp", titleJp)
    requireNonNull("titlePretty", titlePretty)
    requireNonNull("titleEn", titleEn)
    requireNonNull("fallbackTitle", fallbackTitle)
    requireNonNull("tagOffsets", tagOffsets)
    requireNonNull("tagIds", tagIds)
    requireNonNull("tagTypeIds", tagTypeIds)
    requireNonNull("tagNames", tagNames)
    requireNonNull("tagResolvedCounts", tagResolvedCounts)
    requireNonNull("rawTagOffsets", rawTagOffsets)
    requireNonNull("rawTagIds", rawTagIds)
    val n = ids.length
    SoaGuards.requireLength("folderPaths", folderPaths.length, n)
    SoaGuards.requireLength("langOrdinals", langOrdinals.length, n)
    SoaGuards.requireLength("pageCounts", pageCounts.length, n)
    SoaGuards.requireLength("isLocalFlags", isLocalFlags.length, n)
    SoaGuards.requireLength("titleJp", titleJp.length, n)
    SoaGuards.requireLength("titlePretty", titlePretty.length, n)
    SoaGuards.requireLength("titleEn", titleEn.length, n)
    SoaGuards.requireLength("fallbackTitle", fallbackTitle.length, n)
    SoaGuards.requireLength("tagOffsets", tagOffsets.length, n + 1)
    SoaGuards.requireLength("rawTagOffsets", rawTagOffsets.length, n + 1)
    validateMonotonicOffsets("tagOffsets", tagOffsets, n, tagIds.length)
    SoaGuards.requireLength("tagTypeIds", tagTypeIds.length, tagIds.length)
    SoaGuards.requireLength("tagNames", tagNames.length, tagIds.length)
    SoaGuards.requireLength("tagResolvedCounts", tagResolvedCounts.length, tagIds.length)
    validateMonotonicOffsets("rawTagOffsets", rawTagOffsets, n, rawTagIds.length)
    new GalleryBatch(
      count = n,
      ids = SoaGuards.wrapReadOnly(ids),
      folderPaths = SoaGuards.wrapReadOnly(folderPaths),
      langOrdinals = SoaGuards.wrapReadOnly(langOrdinals),
      pageCounts = SoaGuards.wrapReadOnly(pageCounts),
      isLocalFlags = SoaGuards.wrapReadOnly(isLocalFlags),
      titleJp = SoaGuards.wrapReadOnly(titleJp),
      titlePretty = SoaGuards.wrapReadOnly(titlePretty),
      titleEn = SoaGuards.wrapReadOnly(titleEn),
      fallbackTitle = SoaGuards.wrapReadOnly(fallbackTitle),
      tagOffsets = SoaGuards.wrapReadOnly(tagOffsets),
      tagIds = SoaGuards.wrapReadOnly(tagIds),
      tagTypeIds = SoaGuards.wrapReadOnly(tagTypeIds),
      tagNames = SoaGuards.wrapReadOnly(tagNames),
      tagResolvedCounts = SoaGuards.wrapReadOnly(tagResolvedCounts),
      rawTagOffsets = SoaGuards.wrapReadOnly(rawTagOffsets),
      rawTagIds = SoaGuards.wrapReadOnly(rawTagIds)
    )

/*
 * Shared symmetric scoring typeclass (given/using) across WorkRelationEngine
 * and RelatedPlannerEngine to enforce symmetry by construction.
 */
trait SymmetricScorer[A]:
  def similarity(a: A, b: A): Double
