package okay.remote

/** A CHART'S UPPER EDGE, smooth and true, of what jumps between nothing and full speed (tokens a second between an
 * agent's steps): a curve through samples as they were measured — the highest around, and any it would pass under —
 * monotone between two of them (Fritsch–Carlson), so never above what was measured. A pause longer than the reach (a
 * fortieth of the window, three samples at least) is nothing from its first sample to its last; a shorter one is
 * passed over; the ends of the work, and now, are where they were */
object Peaks:
  def of(v: Vector[Double]): Vector[Double] =
    val reach = reachOf(v)
    val slack = v.maxOption.getOrElse(0.0) * 0.02 // a sample this little above the curve makes no bend in it
    val out = v.toArray
    runs(v, reach).foreach { (from, to) =>
      val top = (from to to).filter(i => i == from || i == to ||
        v(i) > 0 && v(i) >= v.slice(math.max(from, i - reach), math.min(to, i + reach) + 1).max).toVector
      def fit(knots: Vector[Int]): Unit =
        curve(knots, v, out)
        // between two knots, the sample most above the curve is a knot too
        val more = knots.zip(knots.drop(1)).flatMap((a, b) =>
          (a + 1 until b).maxByOption(i => v(i) - out(i)).filter(i => v(i) - out(i) > slack))
        if more.nonEmpty then fit((knots ++ more).sorted)
      fit(top) }
    out.toVector

  /** the highest of the last work: the one going on, or the one before the pause now */
  def last(v: Vector[Double]): Option[Double] = runs(v, reachOf(v)).lastOption.map((a, b) => v.slice(a, b + 1).max)

  private def reachOf(v: Vector[Double]): Int = math.max(3, v.size / 40)

  /** where there was work: from its first sample to its last, pauses of `reach` samples and less within */
  private def runs(v: Vector[Double], reach: Int): Vector[(Int, Int)] =
    v.indices.filter(v(_) > 0).foldLeft(Vector.empty[(Int, Int)]) { (rs, i) => rs.lastOption match
      case Some((a, b)) if i - b - 1 <= reach => rs.init :+ (a, i)
      case _ => rs :+ (i, i) }

  /** the monotone cubic through the knots, written at every sample between them */
  private def curve(knots: Vector[Int], v: Vector[Double], out: Array[Double]): Unit =
    val h = knots.zip(knots.drop(1)).map((a, b) => (b - a).toDouble)
    val d = knots.zip(knots.drop(1)).map((a, b) => (v(b) - v(a)) / (b - a))
    val m = knots.indices.toVector.map { k =>
      if k == 0 || k == knots.size - 1 || d(k - 1) * d(k) <= 0 then 0.0
      else
        val (p, q) = (2 * h(k) + h(k - 1), h(k) + 2 * h(k - 1))
        (p + q) / (p / d(k - 1) + q / d(k)) }
    for k <- h.indices; i <- knots(k) to knots(k + 1) do
      val t = (i - knots(k)) / h(k)
      val (t2, t3) = (t * t, t * t * t)
      out(i) = (2 * t3 - 3 * t2 + 1) * v(knots(k)) + (t3 - 2 * t2 + t) * h(k) * m(k) +
        (3 * t2 - 2 * t3) * v(knots(k + 1)) + (t3 - t2) * h(k) * m(k + 1)
