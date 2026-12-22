package halotukozak
package alpaca.internal

import language.experimental.captureChecking
import language.experimental.separationChecking

import halotukozak.commons.Branch.*
import halotukozak.commons.raise.{!!, accumulating, Accumulating, Combine, Ior, Raise}

import scala.quoted.*

// $COVERAGE-OFF$

/** A compile error at `position`; it carries its `quotes`, which the position belongs to. */
private[internal] final class Diagnostic(
  using val quotes: Quotes,
)(
  val message: Shown,
  val position: quotes.reflect.Position,
)

/**
 * The errors a macro expansion has reported so far. It is the scope [[reporting]] opens, as a `given` for [[error]]
 * and [[errorAndAbort]]; `hasErrors` tells whether any was reported, e.g. to skip side effects, such as the grammar
 * export, that need a valid definition.
 */
private[internal] type Diagnostics = ReportingScope

/**
 * Runs one macro expansion. [[error]] and [[errorAndAbort]] report at once; the scope only remembers that something was
 * reported, for `hasErrors` and [[abortOnErrors]]. An aborted expansion is aborted again here, without a second report.
 */
inline private[internal] def reporting[A](inline block: Diagnostics ?=> A): A =
  given Combine[Unit] = (_, _) => ()
  val result = accumulating[Unit, A](block(using new ReportingScope))
  if !result.hasValue then throw new scala.quoted.runtime.StopMacroExpansion
  else result.value

private[internal] final class ReportingScope(using scope: Accumulating[Unit]) extends Raise[Diagnostic]:
  private def report(e: Diagnostic): Unit =
    e.quotes.reflect.report.error(withLocation(using e.quotes)(e.message, e.position), e.position)

  def raise(e: Diagnostic): Nothing =
    report(e)
    scope.raise(())

  /** Reports `e` and goes on with `value`. */
  def recover[A](e: Diagnostic, value: A): A =
    report(e)
    // `!!` on a `Both` notes its error in an accumulating scope and gives its value
    Ior.Both((), value).!!

  def hasErrors: Boolean = scope.hasErrors
  def abortOnErrors(): Unit = scope.abortOnErrors()

/**
 * Reports a compile error at `pos` and gives the [[Default]] value of `T`, e.g. `None` to skip what is reported.
 *
 * Use this instead of `quotes.reflect.report.error`: the position is mandatory, so an error can't silently land on
 * the macro expansion site. Pass `Position.ofMacroExpansion` explicitly when that really is the right place.
 */
private[internal] def error(using Quotes, Diagnostics)[T: Default](message: Shown, pos: quotes.reflect.Position): T =
  summon[Diagnostics].recover(Diagnostic(message, pos), summon[Default[T]]())
private[internal] def error(using Quotes, Diagnostics)[T: Default](message: Shown, source: Source): T =
  val (located, pos) = locate(message, source)
  error(located, pos)

/**
 * Reports a compile error at `pos` and aborts the macro expansion.
 *
 * Use this instead of `quotes.reflect.report.errorAndAbort`: the position is mandatory, so an error can't silently
 * land on the macro expansion site. Pass `Position.ofMacroExpansion` explicitly when that really is the right place.
 */
private[internal] def errorAndAbort(using Quotes, Diagnostics)(message: Shown, pos: quotes.reflect.Position): Nothing =
  summon[Diagnostics].raise(Diagnostic(message, pos))
private[internal] def errorAndAbort(using Quotes, Diagnostics)(message: Shown, source: Source): Nothing =
  val (located, pos) = locate(message, source)
  errorAndAbort(located, pos)

/**
 * Aborts the macro expansion if any error has been reported, without reporting another one: each error is reported
 * at its own position.
 */
private[internal] def abortOnErrors()(using Diagnostics): Unit =
  summon[Diagnostics].abortOnErrors()

/**
 * Reports at `source` when it's in the macro expansion's file; otherwise, since its position can't be rebuilt there,
 * at the macro expansion, with the message naming where `source` is.
 */
private def locate(using quotes: Quotes)(message: Shown, source: Source): (Shown, quotes.reflect.Position) =
  source.toPosition match
    case Some(pos) => (message, pos)
    case None =>
      (show"$message\n(declared at ${source.file.showRaw}:${source.line + 1})", quotes.reflect.Position.ofMacroExpansion)

/**
 * `message`, naming where `pos` is when the compiler shows the error elsewhere.
 *
 * An error from a macro expansion is shown at the outermost inline call, unless that call encloses `pos`; the rest is
 * only in the "Inline stack trace", which IDEs and build servers drop. A parser's tables are expanded at its
 * `extends Parser`, so its errors at a production would show there with no hint of the production.
 */
private def withLocation(using quotes: Quotes)(message: Shown, pos: quotes.reflect.Position): Shown =
  val expansion = quotes.reflect.Position.ofMacroExpansion
  val enclosed =
    pos.sourceFile.path == expansion.sourceFile.path && expansion.start <= pos.start && pos.end <= expansion.end
  if enclosed then message
  else
    val code =
      pos.sourceCode.flatMap(_.linesIterator.nextOption()).fold("".showRaw)(code => show": ${code.trim.showRaw}")
    show"${message.stripLineEnd.showRaw}\n(at line ${pos.startLine + 1}$code)"

// $COVERAGE-ON$
