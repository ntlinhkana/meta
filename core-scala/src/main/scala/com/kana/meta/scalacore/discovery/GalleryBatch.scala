package com.kana.meta.scalacore.discovery

import com.kana.meta.scalacore.common.{DomainTypes, SoaGuards}
import DomainTypes.{GalleryId, PageCount}
import scala.annotation.switch

/*
 * Closed language ADT matching com.kana.meta.core.model.Language ordinals:
 * 0=English, 1=Chinese, 2=Japanese, 3=All, 4=Unknown.
 * Extends java.lang.Enum for a single JVM enum class with zero $anon$ subclasses.
 */
enum GalleryLanguage extends java.lang.Enum[GalleryLanguage]:
  case English, Chinese, Japanese, All, Unknown
  inline def ordinalCode: Int = this.ordinal

object GalleryLanguage:
  inline given CanEqual[GalleryLanguage, GalleryLanguage] = CanEqual.derived

  def fromOrdinalSafe(ord: Int): GalleryLanguage =
    (ord: @switch) match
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
    SoaGuards.requireNonNull("ids", ids)
    SoaGuards.requireNonNull("folderPaths", folderPaths)
    SoaGuards.requireNonNull("langOrdinals", langOrdinals)
    SoaGuards.requireNonNull("pageCounts", pageCounts)
    SoaGuards.requireNonNull("isLocalFlags", isLocalFlags)
    SoaGuards.requireNonNull("titleJp", titleJp)
    SoaGuards.requireNonNull("titlePretty", titlePretty)
    SoaGuards.requireNonNull("titleEn", titleEn)
    SoaGuards.requireNonNull("fallbackTitle", fallbackTitle)
    SoaGuards.requireNonNull("tagOffsets", tagOffsets)
    SoaGuards.requireNonNull("tagIds", tagIds)
    SoaGuards.requireNonNull("tagTypeIds", tagTypeIds)
    SoaGuards.requireNonNull("tagNames", tagNames)
    SoaGuards.requireNonNull("tagResolvedCounts", tagResolvedCounts)
    SoaGuards.requireNonNull("rawTagOffsets", rawTagOffsets)
    SoaGuards.requireNonNull("rawTagIds", rawTagIds)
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
    SoaGuards.validateMonotonicOffsets("tagOffsets", tagOffsets, n, tagIds.length)
    SoaGuards.requireLength("tagTypeIds", tagTypeIds.length, tagIds.length)
    SoaGuards.requireLength("tagNames", tagNames.length, tagIds.length)
    SoaGuards.requireLength("tagResolvedCounts", tagResolvedCounts.length, tagIds.length)
    SoaGuards.validateMonotonicOffsets("rawTagOffsets", rawTagOffsets, n, rawTagIds.length)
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

  private[discovery] def wrapTagOnlyValidated(
      ids: Array[Int],
      langOrdinals: Array[Byte],
      tagOffsets: Array[Int],
      tagTypeIds: Array[Byte],
      tagNames: Array[String],
      tagResolvedCounts: Array[Int]
  ): GalleryBatch =
    SoaGuards.requireNonNull("tagOffsets", tagOffsets)
    SoaGuards.requireNonNull("tagTypeIds", tagTypeIds)
    SoaGuards.requireNonNull("tagNames", tagNames)
    if tagOffsets.length < 1 then
      throw new IllegalArgumentException("SoA array 'tagOffsets' length " + tagOffsets.length + " < 1")
    val n = tagOffsets.length - 1
    val tagCount = tagTypeIds.length
    SoaGuards.requireLength("tagNames", tagNames.length, tagCount)
    SoaGuards.validateMonotonicOffsets("tagOffsets", tagOffsets, n, tagCount)

    val wrappedIds =
      if ids == null || ids.length == 0 then SoaGuards.EmptyIInts
      else
        SoaGuards.requireLength("ids", ids.length, n)
        SoaGuards.wrapReadOnly(ids)

    val wrappedLangs =
      if langOrdinals == null || langOrdinals.length == 0 then SoaGuards.EmptyIBytes
      else
        SoaGuards.requireLength("langOrdinals", langOrdinals.length, n)
        SoaGuards.wrapReadOnly(langOrdinals)

    val wrappedCounts =
      if tagResolvedCounts == null || tagResolvedCounts.length == 0 then SoaGuards.EmptyIInts
      else
        SoaGuards.requireLength("tagResolvedCounts", tagResolvedCounts.length, tagCount)
        SoaGuards.wrapReadOnly(tagResolvedCounts)

    new GalleryBatch(
      count = n,
      ids = wrappedIds,
      folderPaths = SoaGuards.EmptyIStrings,
      langOrdinals = wrappedLangs,
      pageCounts = SoaGuards.EmptyIInts,
      isLocalFlags = SoaGuards.EmptyIBooleans,
      titleJp = SoaGuards.EmptyIStrings,
      titlePretty = SoaGuards.EmptyIStrings,
      titleEn = SoaGuards.EmptyIStrings,
      fallbackTitle = SoaGuards.EmptyIStrings,
      tagOffsets = SoaGuards.wrapReadOnly(tagOffsets),
      tagIds = SoaGuards.EmptyIInts,
      tagTypeIds = SoaGuards.wrapReadOnly(tagTypeIds),
      tagNames = SoaGuards.wrapReadOnly(tagNames),
      tagResolvedCounts = wrappedCounts,
      rawTagOffsets = SoaGuards.EmptyIInts,
      rawTagIds = SoaGuards.EmptyIInts
    )

/*
 * Immutable slim SoA handle carrying only tag arrays (plus optional ids,
 * language ordinals, and resolved tag counts) for tag-only planner operations
 * without allocating dead title, folder, page, or raw-tag arrays.
 */
final class TagOnlyBatch private[discovery] (
    private[discovery] val asGalleryBatch: GalleryBatch
):
  def count: Int = asGalleryBatch.count

/*
 * Shared symmetric scoring typeclass (given/using) across WorkRelationEngine
 * and RelatedPlannerEngine to enforce symmetry by construction.
 */
trait SymmetricScorer[A]:
  def similarity(a: A, b: A): Double
