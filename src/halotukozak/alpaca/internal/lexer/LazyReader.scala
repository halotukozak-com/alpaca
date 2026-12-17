package halotukozak
package alpaca
package internal
package lexer

import java.io.{Closeable, Reader}
import java.nio.charset.{Charset, StandardCharsets}
import java.nio.file.{Files, Path}
import scala.annotation.tailrec
import scala.caps.unsafe.untrackedCaptures
import scala.language.experimental.{captureChecking, separationChecking}
import scala.util.Using

/**
 * A lazy character sequence that reads from a Reader on demand.
 *
 * This class is useful for tokenizing large files without loading them
 * entirely into memory. It buffers characters as they are accessed and
 * can efficiently skip over processed characters.
 *
 * Like the `Reader` it wraps, it is consumed as it is read. Create it with [[LazyReader.from]].
 */
// `reader` is the underlying Reader to read from; `size` is the exact number of chars it yields.
//
// Reading ahead only memoizes, which `ReadCache` hides; just `from`, an `update` method, changes what the input is.
final class LazyReader private[alpaca] (reader: Reader, private var size: Long) extends CharSequence, Closeable, caps.ExclusiveCapability, caps.Stateful:
  private val cache = ReadCache(reader)
  // position in the whole input of the first char not yet skipped
  private var offset: Long = 0

  /**
   * Gets the character at the specified position.
   *
   * This will read from the underlying Reader if necessary.
   *
   * @param pos the position (0-based)
   * @return the character at that position
   * @throws IndexOutOfBoundsException if the position is beyond the end of input
   */
  def charAt(pos: Int): Char = cache.charAt(offset + pos, keepFrom = offset)

  /**
   * Gets the length of the input.
   *
   * @return the length, capped at Int.MaxValue
   */
  def length: Int = math.min(Int.MaxValue, size).toInt

  /**
   * Creates a subsequence.
   *
   * @param start the start position (inclusive)
   * @param end the end position (exclusive)
   * @return a string containing the subsequence
   */
  def subSequence(start: Int, end: Int): CharSequence =
    require(end >= start, s"Invalid subsequence range: start=$start, end=$end")
    cache.substring(offset + start, end - start, keepFrom = offset)

  /**
   * Skips the first count characters.
   *
   * This is used to advance past tokens that have been processed.
   * Only advances the start position; the skipped chars are dropped from the cache when it next fills up.
   *
   * @param count the number of characters to skip
   */
  private[alpaca] update def from(count: Int): Unit =
    offset += count
    size -= count

  override def toString: String = subSequence(0, length).toString

  override def close(): Unit = reader.close()

/**
 * The chars read from `reader` and still needed. Its reads and growth are invisible to the caller, as a position of the
 * input always gives the same char, so it has no capability and `LazyReader.charAt` can stay a plain method.
 */
// `@untrackedCaptures`, as in a memoizing cache: the writes only remember what was read
private final class ReadCache(reader: Reader):
  // `chars(0 until filled)` are the input from position `base`
  @untrackedCaptures private var chars: Array[Char]^{} = caps.freeze(new Array[Char](8192))
  @untrackedCaptures private var base: Long = 0
  @untrackedCaptures private var filled: Int = 0

  def charAt(pos: Long, keepFrom: Long): Char =
    ensure(pos, keepFrom)
    chars((pos - base).toInt)

  def substring(from: Long, length: Int, keepFrom: Long): String =
    ensure(from + length - 1, keepFrom)
    new String(chars, (from - base).toInt, length)

  // reads until `pos` is cached; the chars before `keepFrom` may be dropped
  @tailrec
  private def ensure(pos: Long, keepFrom: Long): Unit =
    if pos - base >= filled then
      if filled == chars.length then makeRoom(keepFrom)
      val charsRead = reader.read(chars, filled, chars.length - filled)
      if charsRead == -1 then
        throw IndexOutOfBoundsException(s"Position ${pos - keepFrom} is out of bounds for LazyReader")
      else
        filled += charsRead
        ensure(pos, keepFrom)

  // drops the skipped chars from the front of the full buffer, and grows it unless that frees at least half of it, so
  // that a long lookahead doesn't shift almost the whole buffer to read only a few chars
  private def makeRoom(keepFrom: Long): Unit =
    val dropped = math.min(keepFrom - base, filled).toInt
    val target = if dropped >= chars.length / 2 then chars else caps.freeze(new Array[Char](chars.length * 2))
    System.arraycopy(chars, dropped, target, 0, filled - dropped)
    chars = target
    base += dropped
    filled -= dropped

/**
 * Factory methods for creating LazyReader instances.
 */
object LazyReader:

  /**
   * Creates a LazyReader from a file path.
   *
   * @param path the path to the file
   * @param charset the character encoding (defaults to UTF-8)
   * @return a new LazyReader
   */
  def from(path: Path, charset: Charset = StandardCharsets.UTF_8): LazyReader^ =
    LazyReader(Files.newBufferedReader(path, charset), charCount(path, charset))

  // `length` counts chars, not bytes, so a file with multi-byte characters has to be decoded once to measure it
  private def charCount(path: Path, charset: Charset): Long =
    Using.resource(Files.newBufferedReader(path, charset)): reader =>
      @tailrec def loop(count: Long): Long = reader.skip(Long.MaxValue) match
        case 0 => count
        case skipped => loop(count + skipped)
      loop(0)
