package halotukozak.alpaca.internal

// capture checking is off here: `derives MCodec` produces a type the capture checker rejects
//   https://github.com/halotukozak-com/alpaca/issues/867

import halotukozak.mcodec.MCodec

import halotukozak.commons.Maybe

import scala.quoted.*

/**
 * Where a lexer or parser rule is defined in the grammar's source.
 *
 * @param line  the 0-based line of the definition
 * @param file  the path of the source file
 * @param start the offset of the definition's first character in `file`
 * @param end   the offset just past the definition's last character in `file`
 */
private[alpaca] final case class Source(line: Int, file: String, start: Int, end: Int) derives MCodec:

  // Compile-time only: coverage cannot see it run.
  // $COVERAGE-OFF$
  /**
   * The definition's position, for reporting compile errors at it.
   *
   * A position can only be rebuilt in the macro expansion's own file (reflection can't open another source file), so
   * this is `null` for a definition elsewhere, such as a `given Resolutions` declared next to, not in, the parser.
   */
  def toPosition(using quotes: Quotes): Maybe[quotes.reflect.Position] =
    import quotes.reflect.Position
    val sourceFile = Position.ofMacroExpansion.sourceFile
    if sourceFile.path == file then Position(sourceFile, start, end) else null
  // $COVERAGE-ON$

private[alpaca] object Source:
  // Compile-time only: coverage cannot see it run.
  // $COVERAGE-OFF$
  def apply(using quotes: Quotes)(pos: quotes.reflect.Position): Source =
    Source(pos.startLine, pos.sourceFile.path, pos.start, pos.end)
  // $COVERAGE-ON$
