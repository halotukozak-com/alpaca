package bench.alpaca

import halotukozak.alpaca.{ctx, lexer, LexerCtx, Token}
import org.openjdk.jmh.annotations.*
import org.openjdk.jmh.infra.Blackhole

import java.util.concurrent.TimeUnit
import scala.compiletime.uninitialized

final case class ValCountCtx(count: Int = 0) extends LexerCtx

final case class VarCountCtx(var count: Int = 0) extends LexerCtx

// the same rule three ways: no assignment, an assignment that copies the context, an assignment in place
private val UntouchedLexer = lexer[LexerCtx.Empty] {
  case "\\s+" => Token.Ignored
  case "[a-z]+" => Token["word"]
}

private val CopyingLexer = lexer[ValCountCtx] {
  case "\\s+" => Token.Ignored
  case "[a-z]+" =>
    ctx.count += 1
    Token["word"]
}

private val InPlaceLexer = lexer[VarCountCtx] {
  case "\\s+" => Token.Ignored
  case "[a-z]+" =>
    ctx.count += 1
    Token["word"]
}

/**
 * Cost of assigning a context field in a lexer rule: the baseline with no assignment, a `val` field (a `copy` per
 * assignment, which also carries the lexer's engine state over) and a `var` field (mutated in place).
 *
 * {{{
 * ./mill benchmarks.alpaca.runJmh LexerCtxAssignmentBenchmark -prof gc
 * }}}
 */
@State(Scope.Benchmark)
@BenchmarkMode(Array(Mode.Throughput))
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@Warmup(iterations = 5)
@Measurement(iterations = 5)
@Fork(1)
class LexerCtxAssignmentBenchmark:

  @Param(Array("50000"))
  var size: String = uninitialized

  private var input: String = uninitialized

  @Setup(Level.Trial)
  def setup(): Unit =
    val unit = "alpha beta gamma delta "
    val builder = new StringBuilder(size.toInt + unit.length)
    while builder.length < size.toInt do builder.append(unit)
    input = builder.toString

  @Benchmark
  def untouched(bh: Blackhole): Unit = bh.consume(UntouchedLexer.tokenize(input))

  @Benchmark
  def copyingAssignment(bh: Blackhole): Unit = bh.consume(CopyingLexer.tokenize(input))

  @Benchmark
  def inPlaceAssignment(bh: Blackhole): Unit = bh.consume(InPlaceLexer.tokenize(input))
