package halotukozak
package alpaca
package internal
package lexer

import language.experimental.captureChecking
import language.experimental.separationChecking

// separation checking is off here: `private var offset` is a mutable variable in a class that does not extend
//   `Stateful` or `Mutable`
//   https://github.com/halotukozak-com/alpaca/issues/873

/**
 * A mutable CharSequence wrapper that makes text advancement O(1).
 *
 * Instead of creating a new String via `subSequence` each time the lexer
 * advances past a token (which copies O(remaining) characters), this class
 * simply increments an internal offset. All CharSequence methods account
 * for the offset transparently.
 *
 * @param underlying the original input string
 * @param offset     the current logical start position (advanced by `from`)
 */
private[alpaca] final class OffsetCharSequence(
  private val underlying: CharSequence,
  private var offset: Int = 0,
) extends CharSequence:

  def length: Int = underlying.length - offset

  def charAt(index: Int): Char = underlying.charAt(index + offset)

  def subSequence(start: Int, end: Int): CharSequence =
    underlying.subSequence(start + offset, end + offset)

  /**
   * Advances the logical start position by `count` characters.
   *
   * This is an O(1) operation that mutates the offset in place,
   * avoiding the O(remaining) cost of `String.subSequence`.
   *
   * @param count number of characters to skip
   * @return this instance (for fluent use)
   */
  def from(count: Int): OffsetCharSequence =
    offset += count
    this

  override def toString: String = underlying.subSequence(offset, underlying.length).toString
