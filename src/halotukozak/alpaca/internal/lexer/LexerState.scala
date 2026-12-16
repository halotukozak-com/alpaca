package halotukozak
package alpaca
package internal
package lexer

import language.experimental.captureChecking
import language.experimental.separationChecking
import language.experimental.separationChecking

/**
 * The engine state of one `tokenize` call, kept out of the context so that a lexer context is just its fields: the
 * input still to be tokenized, the text the last token matched, and the lexeme it produced.
 */
private[alpaca] final class LexerState(var input: CharSequence):
  var lastRawMatched: String = ""
  var lastLexeme: Lexeme[?, ?] | Null = null
