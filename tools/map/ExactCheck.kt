package app.raah.home
// Compares 120 random trips in Pakistan with an exact search over the whole network. Run it after every new road file:
// write the network with ARCS=/tmp/map/turnarcs.bin ROADS=/tmp/map/ids.bin ways ..., copy this file to
// home/src/test/java/app/raah/home/, run ./gradlew :home:testDebugUnitTest --tests '*ExactCheck*' -i, and delete it there.
import org.junit.Test
import java.io.*
import java.nio.*
import java.nio.channels.FileChannel
import java.util.*
class ExactCheck {
  @Test fun exact() {
    val w = RandomAccessFile(File("src/main/assets/roads.map"), "r").use { Ways(it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length())) }
    val ids = RandomAccessFile("/tmp/map/ids.bin", "r").use { it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length()) }.order(ByteOrder.LITTLE_ENDIAN).asIntBuffer(); val file = HashMap<Int, Int>(); for (i in 0 until ids.capacity()) file[ids.get(i)] = i
    val b = RandomAccessFile("/tmp/map/turnarcs.bin", "r").use { it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length()) }.order(ByteOrder.LITTLE_ENDIAN).asIntBuffer()
    val n = b.get(0); val m = (b.capacity() - 1) / 4
    println("nodes $n ${w.nodes} arcs $m")
    val first = IntArray(n + 2); for (i in 0 until m) first[b.get(1 + 4 * i) + 2]++
    for (i in 2..n + 1) first[i] += first[i - 1]
    val to = IntArray(m); val c = IntArray(m); val id = IntArray(m)
    val road = HashMap<Int, MutableList<IntArray>>()
    val rnd = Random(5)
    val picks = List(160) { rnd.nextInt(w.count) }; val want = picks.toHashSet()
    for (i in 0 until m) { val u = b.get(1 + 4 * i); val k = first[u + 1]++; to[k] = b.get(2 + 4 * i); c[k] = b.get(3 + 4 * i); id[k] = b.get(4 + 4 * i) shr 1; if (id[k] >= 0 && id[k] in want) road.getOrPut(id[k]) { ArrayList() }.add(intArrayOf(u, to[k], c[k])) }
    val dist = IntArray(n)
    var same = 0; var none = 0; var bad = 0; var worst = 0L; var sum = 0L; val times = ArrayList<Long>()
    for (q in 0 until picks.size step 4) {
      val s = picks[q]; val ss = road[s] ?: continue
      Arrays.fill(dist, Int.MAX_VALUE); val h = PriorityQueue<Long>()
      for (x in ss) { val v = x[2] / 2; if (v < dist[x[1]]) { dist[x[1]] = v; h.add(v.toLong() shl 32 or x[1].toLong()) } }
      while (h.isNotEmpty()) { val t = h.poll(); val u = t.toInt(); if (dist[u] < (t shr 32).toInt()) continue; for (k in first[u] until first[u + 1]) { val d = dist[u] + c[k]; if (d < dist[to[k]]) { dist[to[k]] = d; h.add(d.toLong() shl 32 or to[k].toLong()) } } }
      for (r in q + 1..q + 3) {
        val t = picks[r]; val tt = road[t] ?: continue
        val exact = tt.filter { dist[it[0]] != Int.MAX_VALUE }.minOfOrNull { dist[it[0]] + it[2] / 2 }
        val now = System.nanoTime()
        val got = w.route(listOf(Snap(w.way(file[s]!!), 0.5, 0.0, 0.0)), null, listOf(Snap(w.way(file[t]!!), 0.5, 0.0, 0.0)))
        val us = (System.nanoTime() - now) / 1000; times.add(us)
        val g = got?.sumOf { it.seconds * 10 }
        if (exact == null && g == null) none++ else if (exact != null && g != null && Math.abs(g - exact) < 3) {
          same++
          // The pieces must join up.
          var px = -1; var py = -1
          for (l in got) { val p = l.way.points; val a = if (l.back) p.size - 2 else 0; val z = if (l.back) 0 else p.size - 2; if (px != -1 && (p[a] != px || p[a + 1] != py)) { println("gap at ${l.way.id}"); bad++ }; px = p[z]; py = p[z + 1]; if (!(if (l.back) l.way.against else l.way.along)) { println("wrong way"); bad++ } }
          Route.of(w, got)
        } else { bad++; println("$s $t exact $exact got $g") }
      }
    }
    times.sort(); println("same $same none $none bad $bad; median ${times[times.size / 2]} us, worst ${times.last()} us")
  }
}
