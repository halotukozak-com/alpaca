package halotukozak
package alpaca.internal

import language.experimental.captureChecking
import language.experimental.separationChecking

import scala.annotation.publicInBinary
import scala.reflect.ClassTag

extension (dummy: Array.type) private[alpaca] def better: BetterArray.type = BetterArray

@publicInBinary private[alpaca] object BetterArray:
  def tabulate[T: ClassTag](n: Int)(f: Int => T): Array[T] =
    if n <= 0 then Array.empty[T]
    else
      val array = new Array[T](n)
      var i = 0
      while i < n do
        array(i) = f(i)
        i += 1
      array
