package halotukozak
package alpaca
package internal
package lexer

import language.experimental.captureChecking
import language.experimental.separationChecking

/**
 * The engine state of one `tokenize` call, kept out of the context so that a lexer context is just its fields: the
 * input still to be tokenized, the text the last token matched, and the lexeme it produced.
 *
 * Its vars are untracked rather than making it a `caps.Mutable`: the hook that writes it would then need a `^` in a
 * type the `lexer` macro inlines into call sites, which the compiler rejects there under `-Xcheck-macros`.
 */
private[alpaca] final class LexerState(@caps.unsafe.untrackedCaptures var input: CharSequence):
  @caps.unsafe.untrackedCaptures
  var lastRawMatched: String = ""
  @caps.unsafe.untrackedCaptures
  var lastLexeme: Lexeme[?, ?] | Null = null
