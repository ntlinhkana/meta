package com.kana.meta.scalacore.query

import com.kana.meta.scalacore.common.DomainTypes.{GalleryId, PageIndex}
import scala.beans.BeanProperty

/*
 * Java-flat immutable DTO returned by QueryFacade.parseDeepLink.
 * kindOrd: 0=Home, 1=Favorites, 2=Random, 3=Search, 4=TagFeed,
 *          5=GalleryDetail, 6=ReaderPage, 7=ManageTags.
 */
final class DeepLinkDto(
    @BeanProperty val kindOrd: Int,
    @BeanProperty val textArg: String,
    @BeanProperty val intArg1: Int,
    @BeanProperty val intArg2: Int,
    @BeanProperty val sortOrd: Int,
    @BeanProperty val tagTypeOrd: Int
)

/*
 * Standalone Scala singleton facade (no companion class -> clean static JVM
 * forwarders callable directly from Kotlin without MODULE$).
 */
object QueryFacade:

  def parseJumpTargetPacked(rawInput: String): Long =
    NavigationTargetEngine.packJumpTarget(
      NavigationTargetEngine.parseJumpTarget(rawInput)
    ).raw

  def formatHistoryToken(galleryId: Int, pageOneBased: Int): String =
    val pageOpt = if pageOneBased > 0 then Some(PageIndex(pageOneBased)) else None
    NavigationTargetEngine.formatHistoryToken(GalleryId(galleryId), pageOpt)

  def extractClipboardJumpTargetPacked(rawClipboardText: String): Long =
    NavigationTargetEngine.packJumpTarget(
      NavigationTargetEngine.extractClipboardJumpTarget(rawClipboardText)
    ).raw

  def findInlineJumpSpansFlat(text: String): Array[Int] =
    NavigationTargetEngine.findInlineJumpSpans(text)

  def parseDeepLink(
      rawUrl: String,
      configuredMirror: String,
      originalHost: String
  ): DeepLinkDto =
    NavigationTargetEngine.parseDeepLink(rawUrl, configuredMirror, originalHost) match
      case None => null
      case Some(target) =>
        target match
          case NavigationTarget.Home =>
            new DeepLinkDto(0, "", 0, 0, 0, 0)
          case NavigationTarget.Favorites =>
            new DeepLinkDto(1, "", 0, 0, 0, 0)
          case NavigationTarget.Random =>
            new DeepLinkDto(2, "", 0, 0, 0, 0)
          case NavigationTarget.Search(q, sort) =>
            new DeepLinkDto(3, q, 0, 0, sort.ordinalCode, 0)
          case NavigationTarget.TagFeed(tagType, slug, sort) =>
            new DeepLinkDto(4, slug, 0, 0, sort.ordinalCode, tagType.id)
          case NavigationTarget.GalleryDetail(gid) =>
            new DeepLinkDto(5, "", gid.raw, 0, 0, 0)
          case NavigationTarget.ReaderPage(gid, page) =>
            new DeepLinkDto(6, "", gid.raw, page.raw, 0, 0)
          case NavigationTarget.ManageTags(tabIdx) =>
            new DeepLinkDto(7, "", tabIdx, 0, 0, 0)
