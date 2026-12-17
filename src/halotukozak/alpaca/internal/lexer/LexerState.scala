package halotukozak
package alpaca
package internal
package lexer

import scala.language.experimental.{captureChecking, separationChecking}

/**
 * The engine state of one `tokenize` call, kept out of the context so that a lexer context is just its fields: the
 * input still to be tokenized, the text the last token matched, and the lexeme it produced.
 */
private[alpaca] final class LexerState(var input: LexerInput^) extends caps.Mutable:
  var lastRawMatched: String = ""
  var lastLexeme: Lexeme[?, ?] | Null = null

/** A `CharSequence` that the lexer advances in place, past each token it matches. */
trait LexerInput extends CharSequence, caps.Mutable:
  private[alpaca] update def from(count: Int): Unit
