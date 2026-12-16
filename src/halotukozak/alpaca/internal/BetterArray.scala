package halotukozak
package alpaca.internal

import language.experimental.captureChecking
import language.experimental.separationChecking

import scala.annotation.publicInBinary
import scala.reflect.ClassTag

extension (dummy: Array.type) inline private[alpaca] def better: BetterArray.type = BetterArray

@publicInBinary private[alpaca] object BetterArray:
  type FreshArray[T] = Array[T]^

  inline def tabulate[T: ClassTag](n: Int)(inline f: Int => T): Array[T] =
    if n <= 0 then Array.empty[T]
    else
      // TODO: drop the explicit type once the compiler keeps inferred types inferred across compilation units
      //   https://github.com/scala/scala3/issues/27563
      //   an alias, because a `^` written here fails at call sites without capture checking
      val array: FreshArray[T] = new Array[T](n)
      var i = 0
      while i < n do
        array(i) = f(i)
        i += 1
      array
