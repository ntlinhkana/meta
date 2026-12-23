package com.kana.meta.scalacore.common

/*
 * Zero-cost opaque domain primitives, compile-time inline CanEqual givens
 * (zero runtime lazy-val / VarHandle fields), immutable SoA guards, cached
 * empty arrays (zero ClassTag pulls), and Unit-returning Java collection/SB
 * mutator extensions shared across all :core-scala engines.
 */
object DomainTypes:

  opaque type GalleryId = Int
  object GalleryId:
    inline def apply(value: Int): GalleryId = value
    inline def fromPositive(value: Int): Option[GalleryId] =
      if value > 0 then Some(value) else None
    inline def fromValidCode(value: Int): Option[GalleryId] =
      if value >= 1 && value <= 9_999_999 then Some(value) else None
    inline given CanEqual[GalleryId, GalleryId] = CanEqual.derived
    extension (id: GalleryId)
      inline def raw: Int = id
      inline def isPositive: Boolean = id > 0

  opaque type PageCount = Int
  object PageCount:
    inline def apply(value: Int): PageCount = if value < 0 then 0 else value
    inline given CanEqual[PageCount, PageCount] = CanEqual.derived
    extension (p: PageCount)
      inline def raw: Int = p
      inline def maxWith(other: PageCount): PageCount =
        if p >= other then p else other
      inline def absDiff(other: PageCount): Int =
        val d = p - other
        if d < 0 then -d else d

  opaque type PageIndex = Int
  object PageIndex:
    inline def apply(value: Int): PageIndex = value
    inline def validJumpPage(value: Int): Option[PageIndex] =
      if value >= 1 && value <= 5000 then Some(value) else None
    inline given CanEqual[PageIndex, PageIndex] = CanEqual.derived
    extension (p: PageIndex)
      inline def raw: Int = p
      inline def isAfterFirst: Boolean = p > 1

  opaque type EpochMs = Long
  object EpochMs:
    inline def apply(value: Long): EpochMs = value
    inline given CanEqual[EpochMs, EpochMs] = CanEqual.derived
    extension (t: EpochMs)
      inline def raw: Long = t
      inline def plus(delta: DurationMs): EpochMs = t + delta.raw
      inline def elapsedSince(earlier: EpochMs): DurationMs =
        DurationMs.clampNonNegative(t - earlier)
      inline def isBefore(other: EpochMs): Boolean = t < other
      inline def isAfter(other: EpochMs): Boolean = t > other

  opaque type DurationMs = Long
  object DurationMs:
    inline def apply(value: Long): DurationMs = value
    inline def clampNonNegative(value: Long): DurationMs =
      if value < 0L then 0L else value
    inline given CanEqual[DurationMs, DurationMs] = CanEqual.derived
    extension (d: DurationMs)
      inline def raw: Long = d
      inline def toSecondsCeilAtLeastOne: Int =
        if d <= 0L then 1
        else if d >= Long.MaxValue - 999L then Int.MaxValue
        else
          val s = (d + 999L) / 1000L
          if s <= 1L then 1
          else if s >= Int.MaxValue.toLong then Int.MaxValue
          else s.toInt

  opaque type NormalizedStem = String
  object NormalizedStem:
    inline def apply(value: String): NormalizedStem = value
    val Empty: NormalizedStem = ""
    inline given CanEqual[NormalizedStem, NormalizedStem] = CanEqual.derived
    extension (s: NormalizedStem)
      inline def raw: String = s
      inline def isEmpty: Boolean = (s: String).isEmpty
      inline def nonEmpty: Boolean = !(s: String).isEmpty
      inline def length: Int = (s: String).length

  opaque type UnitScore = Double
  object UnitScore:
    val Zero: UnitScore = 0.0
    val One: UnitScore = 1.0
    inline def clamped(value: Double): UnitScore =
      if java.lang.Double.isNaN(value) || value <= 0.0 then 0.0
      else if value >= 1.0 then 1.0
      else value
    inline given CanEqual[UnitScore, UnitScore] = CanEqual.derived
    extension (u: UnitScore)
      inline def raw: Double = u
      inline def maxWith(other: UnitScore): UnitScore =
        if u >= other then u else other

  opaque type PartNum = Int
  object PartNum:
    inline def apply(value: Int): PartNum = value
    val Prologue: PartNum = 0
    val Extra: PartNum = 99
    inline given CanEqual[PartNum, PartNum] = CanEqual.derived
    extension (p: PartNum)
      inline def raw: Int = p
      inline def isPrologue: Boolean = p == 0
      inline def isExtra: Boolean = p == 99

  opaque type PackedState = Long
  object PackedState:
    inline def apply(value: Long): PackedState = value
    val Absent: PackedState = -1L
    inline def packTwoInts(hi: Int, lo: Int): PackedState =
      (hi.toLong << 32) | (lo.toLong & 0xffffffffL)
    inline given CanEqual[PackedState, PackedState] = CanEqual.derived
    extension (p: PackedState)
      inline def raw: Long = p
      inline def highInt: Int = (p >>> 32).toInt
      inline def lowInt: Int = (p & 0xffffffffL).toInt

  inline def absDiffLong(a: Long, b: Long): Long =
    if a >= b then a - b else b - a

object MutExt:
  extension (sb: java.lang.StringBuilder)
    inline def put(s: String): Unit =
      val _ = sb.append(s)
    inline def putChar(c: Char): Unit =
      val _ = sb.append(c)
    inline def putInt(v: Int): Unit =
      val _ = sb.append(v)
    inline def putLong(v: Long): Unit =
      val _ = sb.append(v)
    inline def putSub(s: String, start: Int, end: Int): Unit =
      val _ = sb.append(s, start, end)

  extension [A](col: java.util.Collection[A])
    inline def addUnit(value: A): Unit =
      val _ = col.add(value)

  extension [K, V](map: java.util.Map[K, V])
    inline def putUnit(key: K, value: V): Unit =
      val _ = map.put(key, value)

object SoaGuards:
  val EmptyBytes: Array[Byte] = new Array[Byte](0)
  val EmptyInts: Array[Int] = new Array[Int](0)
  val EmptyLongs: Array[Long] = new Array[Long](0)
  val EmptyDoubles: Array[Double] = new Array[Double](0)
  val EmptyFloats: Array[Float] = new Array[Float](0)
  val EmptyBooleans: Array[Boolean] = new Array[Boolean](0)
  val EmptyStrings: Array[String] = new Array[String](0)

  val EmptyIBytes: IArray[Byte] = IArray.unsafeFromArray(EmptyBytes)
  val EmptyIInts: IArray[Int] = IArray.unsafeFromArray(EmptyInts)
  val EmptyILongs: IArray[Long] = IArray.unsafeFromArray(EmptyLongs)
  val EmptyIDoubles: IArray[Double] = IArray.unsafeFromArray(EmptyDoubles)
  val EmptyIFloats: IArray[Float] = IArray.unsafeFromArray(EmptyFloats)
  val EmptyIBooleans: IArray[Boolean] = IArray.unsafeFromArray(EmptyBooleans)
  val EmptyIStrings: IArray[String] = IArray.unsafeFromArray(EmptyStrings)

  inline def wrapReadOnly[A](arr: Array[A]): IArray[A] =
    IArray.unsafeFromArray(arr)

  def safeWrapBytes(arr: Array[Byte]): IArray[Byte] =
    if arr == null || arr.length == 0 then EmptyIBytes else IArray.unsafeFromArray(arr)

  def safeWrapInts(arr: Array[Int]): IArray[Int] =
    if arr == null || arr.length == 0 then EmptyIInts else IArray.unsafeFromArray(arr)

  def safeWrapLongs(arr: Array[Long]): IArray[Long] =
    if arr == null || arr.length == 0 then EmptyILongs else IArray.unsafeFromArray(arr)

  def safeWrapDoubles(arr: Array[Double]): IArray[Double] =
    if arr == null || arr.length == 0 then EmptyIDoubles else IArray.unsafeFromArray(arr)

  def safeWrapFloats(arr: Array[Float]): IArray[Float] =
    if arr == null || arr.length == 0 then EmptyIFloats else IArray.unsafeFromArray(arr)

  def safeWrapBooleans(arr: Array[Boolean]): IArray[Boolean] =
    if arr == null || arr.length == 0 then EmptyIBooleans else IArray.unsafeFromArray(arr)

  def safeWrapStrings(arr: Array[String]): IArray[String] =
    if arr == null || arr.length == 0 then EmptyIStrings else IArray.unsafeFromArray(arr)

  inline def requireNonNull(name: String, ref: AnyRef): Unit =
    if ref == null then
      throw new IllegalArgumentException(s"SoA array '$name' must not be null")

  inline def requireLength(name: String, actual: Int, expected: Int): Unit =
    if actual != expected then
      throw new IllegalArgumentException(s"SoA array '$name' length $actual != expected $expected")

  inline def requireIndexInBounds(name: String, idx: Int, count: Int): Unit =
    if idx < 0 || idx >= count then
      throw new IllegalArgumentException(s"SoA index '$name'=$idx out of bounds [0, $count)")

  def validateMonotonicOffsets(name: String, offsets: Array[Int], count: Int, backingLen: Int): Unit =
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

  inline def clampInt(v: Int, minVal: Int, maxVal: Int): Int =
    if v < minVal then minVal else if v > maxVal then maxVal else v

  inline def clampDouble(v: Double, minVal: Double, maxVal: Double): Double =
    if java.lang.Double.isNaN(v) || v < minVal then minVal
    else if v > maxVal then maxVal
    else v

  inline def clampFloat(v: Float, minVal: Float, maxVal: Float): Float =
    if java.lang.Float.isNaN(v) || v < minVal then minVal
    else if v > maxVal then maxVal
    else v

  /*
   * Zero-ClassTag, zero-Predef pipe-delimited constant string set loader.
   */
  def setFromPipe(packed: String): java.util.HashSet[String] =
    val out = new java.util.HashSet[String]()
    val len = packed.length
    var start = 0
    while start <= len do
      val bar = packed.indexOf('|', start)
      val end = if bar < 0 then len else bar
      if end > start then
        val _ = out.add(packed.substring(start, end))
      if bar < 0 then start = len + 1 else start = bar + 1
    out

  def arrayFromPipe(packed: String): Array[String] =
    val list = new java.util.ArrayList[String]()
    val len = packed.length
    var start = 0
    while start <= len do
      val bar = packed.indexOf('|', start)
      val end = if bar < 0 then len else bar
      if end > start then
        val _ = list.add(packed.substring(start, end))
      if bar < 0 then start = len + 1 else start = bar + 1
    list.toArray(new Array[String](list.size()))

  def copyStringSet(src: java.util.Set[String]): Array[String] =
    if src == null || src.isEmpty then EmptyStrings
    else src.toArray(new Array[String](src.size()))
