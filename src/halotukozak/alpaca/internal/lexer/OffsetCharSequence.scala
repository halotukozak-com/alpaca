package halotukozak
package alpaca
package internal
package lexer

import language.experimental.captureChecking
import language.experimental.separationChecking

/**
 * A view of `underlying` from `offset` on, so that advancing past a token is O(1): `String.subSequence` would copy the
 * O(remaining) characters each time.
 *
 * @param underlying the original input string
 * @param offset     the logical start position
 */
private[alpaca] final class OffsetCharSequence(
  private val underlying: CharSequence,
  private val offset: Int = 0,
) extends CharSequence:

  def length: Int = underlying.length - offset

  def charAt(index: Int): Char = underlying.charAt(index + offset)

  def subSequence(start: Int, end: Int): CharSequence =
    underlying.subSequence(start + offset, end + offset)

  /** The view starting `count` characters further on. */
  def from(count: Int): OffsetCharSequence = OffsetCharSequence(underlying, offset + count)

  override def toString: String = underlying.subSequence(offset, underlying.length).toString
