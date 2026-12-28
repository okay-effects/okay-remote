package okay.remote

/** A CHART'S SMOOTH LINE over what jumps between nothing and full speed (tokens a second between an agent's steps) */
object Peaks:
  /** a line over the highest points: the maximum of the samples around each, then the mean of those — never under a
   * sample, and a gap longer than the reach (a fortieth of the window to each side, three samples at least) still seen */
  def of(v: Vector[Double]): Vector[Double] =
    val reach = math.max(3, v.size / 40)
    def around(xs: Vector[Double], i: Int) = xs.slice(i - reach, i + reach + 1)
    val top = v.indices.toVector.map(i => around(v, i).max)
    top.indices.toVector.map { i => val a = around(top, i); a.sum / a.size }
