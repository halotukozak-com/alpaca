package halotukozak
package alpaca
package internal
package lexer

import language.experimental.captureChecking
import language.experimental.separationChecking

/**
 * A view of the rest of a CharSequence, which makes advancing past a token O(1).
 *
 * A `String.subSequence` per token would copy all the remaining characters; this class only moves an offset into the
 * same underlying text.
 *
 * @param underlying the original input string
 * @param offset     where the view starts
 */
private[alpaca] final class OffsetCharSequence(
  private val underlying: CharSequence,
  private val offset: Int = 0,
) extends CharSequence:

  def length: Int = underlying.length - offset

  def charAt(index: Int): Char = underlying.charAt(index + offset)

  def subSequence(start: Int, end: Int): CharSequence =
    underlying.subSequence(start + offset, end + offset)

  /** The view without its first `count` characters; this one is left as it is. */
  def from(count: Int): OffsetCharSequence = OffsetCharSequence(underlying, offset + count)

  override def toString: String = underlying.subSequence(offset, underlying.length).toString
