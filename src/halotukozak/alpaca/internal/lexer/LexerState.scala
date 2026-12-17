package halotukozak
package alpaca
package internal
package lexer

import scala.language.experimental.{captureChecking, separationChecking}

/**
 * The engine state of one `tokenize` call, kept out of the context so that a lexer context is just its fields: the
 * input still to be tokenized, the text the last token matched, and the lexeme it produced.
 */
// not `Mutable`, here and in the inputs: its `Unscoped` classifier keeps a `CharSequence^` from being matched as one of
//   the input classes
private[alpaca] final class LexerState(var input: CharSequence^) extends caps.ExclusiveCapability, caps.Stateful:
  var lastRawMatched: String = ""
  var lastLexeme: Lexeme[?, ?] | Null = null
