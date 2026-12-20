package com.example.game

import java.util.ArrayDeque
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Procedural 19x19 Backrooms Level 0 maze generator.
 * Uses randomized DFS carving followed by loop braiding, open chamber carving,
 * hazard-stripe landmark pillars, farthest-point fuse placement, and multi-entity safe spawns.
 *
 * Tile legend:
 *  0 = Open damp carpet corridor
 *  1 = Standard mono-yellow wallpaper wall
 *  2 = Stained/hazard-band landmark pillar or sector wall
 *  3 = Emergency Exit door wall (on outer north boundary)
 */
class BackroomsMaze {
    val rows: Int = 19
    val cols: Int = 19
    val cellSize: Float = 3.4f
    val wallHeight: Float = 3.35f

    var grid: Array<IntArray> = Array(rows) { IntArray(cols) { 1 } }
        private set

    var mazeSeed: Long = 0L
        private set

    var version: Int = 0
        private set

    var exitDoorCell: GridCell = GridCell(9, 0)
        private set

    var playerSpawnCell: GridCell = GridCell(9, 17)
        private set

    var playerSpawnYaw: Float = 0f
        private set

    var initialFuses: List<GridCell> = emptyList()
        private set

    var chaserSpawnCells: List<GridCell> = emptyList()
        private set

    var openCells: List<GridCell> = emptyList()
        private set

    var menuCamCell: GridCell = GridCell(9, 9)
        private set

    var menuCamYaw: Float = 0f
        private set

    // Preallocated BFS scratch buffers (zero GC allocations during chases)
    private val bfsVisited = IntArray(rows * cols)
    private val bfsParent = IntArray(rows * cols)
    private val bfsQueue = IntArray(rows * cols)
    private val cardinalDirs = intArrayOf(1, 0, -1, 0, 0, 1, 0, -1)
    private var bfsStamp = 1

    init {
        regenerate(seed = System.currentTimeMillis())
    }

    /**
     * Generates a fresh connected looping Backrooms maze with open rooms,
     * well-spaced fuses, and safe spawn points for all 5 chasers.
     */
    fun regenerate(seed: Long = System.nanoTime()) {
        mazeSeed = seed
        val rnd = Random(seed)
        val g = Array(rows) { IntArray(cols) { 1 } }

        // 1. Randomized Recursive Backtracker (DFS) on odd cells for guaranteed connectivity
        val stack = ArrayDeque<GridCell>()
        val startC = 1 + rnd.nextInt((cols - 2) / 2) * 2
        val startR = 1 + rnd.nextInt((rows - 2) / 2) * 2
        g[startR][startC] = 0
        stack.addLast(GridCell(startC, startR))

        val dirs = arrayOf(
            intArrayOf(2, 0),
            intArrayOf(-2, 0),
            intArrayOf(0, 2),
            intArrayOf(0, -2),
        )

        while (stack.isNotEmpty()) {
            val curr = stack.last()
            val neighbors = mutableListOf<GridCell>()
            for (d in dirs) {
                val nc = curr.col + d[0]
                val nr = curr.row + d[1]
                if (nc in 1 until cols - 1 && nr in 1 until rows - 1 && g[nr][nc] == 1) {
                    neighbors.add(GridCell(nc, nr))
                }
            }
            if (neighbors.isNotEmpty()) {
                val next = neighbors[rnd.nextInt(neighbors.size)]
                val midC = (curr.col + next.col) / 2
                val midR = (curr.row + next.row) / 2
                g[midR][midC] = 0
                g[next.row][next.col] = 0
                stack.addLast(next)
            } else {
                stack.removeLast()
            }
        }

        // 2. Braid / carve loops so players can juke 5 chasers around corridors instead of getting trapped
        for (r in 2 until rows - 2) {
            for (c in 2 until cols - 2) {
                if (g[r][c] == 1) {
                    val horizontalBridge = g[r][c - 1] == 0 && g[r][c + 1] == 0
                    val verticalBridge = g[r - 1][c] == 0 && g[r + 1][c] == 0
                    if ((horizontalBridge || verticalBridge) && rnd.nextFloat() < 0.36f) {
                        g[r][c] = 0
                    }
                }
            }
        }

        // 3. Eliminate nearly all dead ends by knocking out one wall into an adjacent open path
        val cardinal = arrayOf(intArrayOf(1, 0), intArrayOf(-1, 0), intArrayOf(0, 1), intArrayOf(0, -1))
        for (r in 1 until rows - 1) {
            for (c in 1 until cols - 1) {
                if (g[r][c] != 0) continue
                val wallNeighbors = mutableListOf<GridCell>()
                for (d in cardinal) {
                    val nc = c + d[0]
                    val nr = r + d[1]
                    if (nc in 1 until cols - 1 && nr in 1 until rows - 1 && g[nr][nc] == 1) {
                        val beyondC = nc + d[0]
                        val beyondR = nr + d[1]
                        if (beyondC in 1 until cols - 1 && beyondR in 1 until rows - 1 && g[beyondR][beyondC] == 0) {
                            wallNeighbors.add(GridCell(nc, nr))
                        }
                    }
                }
                val openCount = cardinal.count { d -> g[r + d[1]][c + d[0]] == 0 }
                if (openCount <= 1 && wallNeighbors.isNotEmpty()) {
                    val knock = wallNeighbors[rnd.nextInt(wallNeighbors.size)]
                    g[knock.row][knock.col] = 0
                }
            }
        }

        // 4. Carve 3 authentic Backrooms mini-rooms (open 3x3 pockets) for landmark variety
        val roomCenters = listOf(
            GridCell(5, 5),
            GridCell(13, 5),
            GridCell(9, 10),
        )
        for (center in roomCenters) {
            for (dr in -1..1) {
                for (dc in -1..1) {
                    val rr = (center.row + dr).coerceIn(1, rows - 2)
                    val cc = (center.col + dc).coerceIn(1, cols - 2)
                    g[rr][cc] = 0
                }
            }
        }

        // 5. Mark scattered single/corner interior walls as hazard-striped landmark pillars (tile = 2)
        for (r in 2 until rows - 2) {
            for (c in 2 until cols - 2) {
                if (g[r][c] == 1) {
                    val adjOpen = cardinal.count { d -> g[r + d[1]][c + d[0]] == 0 }
                    if (adjOpen >= 3 || (adjOpen >= 2 && rnd.nextFloat() < 0.22f)) {
                        g[r][c] = 2
                    }
                }
            }
        }

        // 6. Pick Exit Door along outer north wall bordering an open row-1 corridor
        val northCandidates = (3 until cols - 3).filter { g[1][it] == 0 }
        val exitCol = if (northCandidates.isNotEmpty()) {
            northCandidates[rnd.nextInt(northCandidates.size)]
        } else {
            cols / 2
        }
        g[1][exitCol] = 0
        g[0][exitCol] = 3
        exitDoorCell = GridCell(exitCol, 0)

        grid = g

        // 7. Collect all open cells
        val opens = mutableListOf<GridCell>()
        for (r in 1 until rows - 1) {
            for (c in 1 until cols - 1) {
                if (g[r][c] == 0) opens.add(GridCell(c, r))
            }
        }
        openCells = opens

        // 8. Pick player spawn in southern third, farthest nicely from exit
        val southCandidates = opens.filter { it.row >= rows - 4 }
        playerSpawnCell = if (southCandidates.isNotEmpty()) {
            southCandidates[rnd.nextInt(southCandidates.size)]
        } else {
            opens.maxByOrNull { it.row } ?: GridCell(cols / 2, rows - 2)
        }
        playerSpawnYaw = computeBestSightlineYaw(playerSpawnCell)

        // 9. Greedy farthest-point placement for 3 glowing Fuses
        val chosenFuses = mutableListOf<GridCell>()
        repeat(3) {
            val best = opens
                .filter { cell ->
                    cell != playerSpawnCell &&
                        cell.row >= 2 &&
                        chosenFuses.none { it == cell }
                }
                .maxByOrNull { cell ->
                    val dPlayer = hypot((cell.col - playerSpawnCell.col).toFloat(), (cell.row - playerSpawnCell.row).toFloat())
                    val dExit = hypot((cell.col - exitDoorCell.col).toFloat(), (cell.row - exitDoorCell.row).toFloat())
                    val dFuses = if (chosenFuses.isEmpty()) {
                        dPlayer * 1.1f
                    } else {
                        chosenFuses.minOf { hypot((cell.col - it.col).toFloat(), (cell.row - it.row).toFloat()) }
                    }
                    minOf(dPlayer, dFuses * 1.25f) + dExit * 0.15f + rnd.nextFloat() * 0.8f
                }
            if (best != null) chosenFuses.add(best)
        }
        initialFuses = chosenFuses

        // 10. Place 5 Chasers well spread across the maze & safely far from player spawn
        val chosenSpawns = mutableListOf<GridCell>()
        repeat(ChaserRoster.ALL.size) {
            val candidatePool = opens.filter { cell ->
                val dPlayer = hypot((cell.col - playerSpawnCell.col).toFloat(), (cell.row - playerSpawnCell.row).toFloat())
                dPlayer >= 7.5f && chosenSpawns.none { it == cell }
            }.ifEmpty {
                opens.filter { cell ->
                    cell != playerSpawnCell && chosenSpawns.none { it == cell }
                }
            }
            val pick = if (chosenSpawns.isEmpty()) {
                candidatePool.maxByOrNull {
                    hypot((it.col - playerSpawnCell.col).toFloat(), (it.row - playerSpawnCell.row).toFloat()) + rnd.nextFloat() * 2f
                }
            } else {
                candidatePool.maxByOrNull { cell ->
                    val minOther = chosenSpawns.minOf {
                        hypot((cell.col - it.col).toFloat(), (cell.row - it.row).toFloat())
                    }
                    val dPlayer = hypot((cell.col - playerSpawnCell.col).toFloat(), (cell.row - playerSpawnCell.row).toFloat())
                    minOf(minOther * 1.4f, dPlayer) + rnd.nextFloat() * 1.6f
                }
            }
            chosenSpawns.add(pick ?: GridCell(1, 1))
        }
        chaserSpawnCells = chosenSpawns

        // 11. Pick scenic corridor cell for live 3D Menu showcase
        val midCandidates = opens.filter { it.row in 5..12 && it.col in 4..14 }
        val menuPick = midCandidates.maxByOrNull { longestCorridorRun(it) } ?: opens.first()
        menuCamCell = menuPick
        menuCamYaw = computeBestSightlineYaw(menuPick)

        version++
    }

    private fun longestCorridorRun(cell: GridCell): Int {
        val dirs = arrayOf(intArrayOf(0, -1), intArrayOf(1, 0), intArrayOf(0, 1), intArrayOf(-1, 0))
        return dirs.maxOf { d ->
            var steps = 0
            var cc = cell.col
            var rr = cell.row
            while (!isSolid(cc + d[0], rr + d[1])) {
                cc += d[0]
                rr += d[1]
                steps++
            }
            steps
        }
    }

    private fun computeBestSightlineYaw(cell: GridCell): Float {
        val dirs = arrayOf(intArrayOf(0, -1), intArrayOf(1, 0), intArrayOf(0, 1), intArrayOf(-1, 0))
        var bestDx = 0
        var bestDz = -1
        var bestLen = -1
        for (d in dirs) {
            var steps = 0
            var cc = cell.col
            var rr = cell.row
            while (!isSolid(cc + d[0], rr + d[1])) {
                cc += d[0]
                rr += d[1]
                steps++
            }
            if (steps > bestLen) {
                bestLen = steps
                bestDx = d[0]
                bestDz = d[1]
            }
        }
        // Yaw formula matches forward = (sin(yaw), -cos(yaw))
        return atan2(bestDx.toFloat(), -bestDz.toFloat())
    }

    fun cellCenterX(col: Int): Float = (col + 0.5f) * cellSize
    fun cellCenterZ(row: Int): Float = (row + 0.5f) * cellSize

    fun worldToCol(x: Float): Int = floor(x / cellSize).toInt().coerceIn(0, cols - 1)
    fun worldToRow(z: Float): Int = floor(z / cellSize).toInt().coerceIn(0, rows - 1)

    fun tileAt(col: Int, row: Int): Int {
        if (col < 0 || row < 0 || col >= cols || row >= rows) return 1
        return grid[row][col]
    }

    fun isSolid(col: Int, row: Int): Boolean = tileAt(col, row) != 0

    fun isSolidForPlayer(col: Int, row: Int, exitUnlocked: Boolean): Boolean {
        val tile = tileAt(col, row)
        if (tile == 0) return false
        if (tile == 3 && exitUnlocked) return false
        return true
    }

    fun createFuses(): List<FusePickup> = initialFuses.mapIndexed { idx, cell ->
        FusePickup(
            id = idx,
            col = cell.col,
            row = cell.row,
            x = cellCenterX(cell.col),
            z = cellCenterZ(cell.row),
            collected = false,
        )
    }

    fun resolveCollisionInto(
        x: Float,
        z: Float,
        radius: Float,
        allowExitPass: Boolean,
        out: FloatArray,
    ) {
        var outX = x
        var outZ = z
        val minCol = (floor((outX - radius) / cellSize).toInt() - 1).coerceAtLeast(0)
        val maxCol = (floor((outX + radius) / cellSize).toInt() + 1).coerceAtMost(cols - 1)
        val minRow = (floor((outZ - radius) / cellSize).toInt() - 1).coerceAtLeast(0)
        val maxRow = (floor((outZ + radius) / cellSize).toInt() + 1).coerceAtMost(rows - 1)
        val radiusSq = radius * radius

        repeat(2) {
            for (r in minRow..maxRow) {
                for (c in minCol..maxCol) {
                    if (!isSolidForPlayer(c, r, allowExitPass)) continue
                    val boxMinX = c * cellSize
                    val boxMaxX = (c + 1) * cellSize
                    val boxMinZ = r * cellSize
                    val boxMaxZ = (r + 1) * cellSize

                    val closestX = outX.coerceIn(boxMinX, boxMaxX)
                    val closestZ = outZ.coerceIn(boxMinZ, boxMaxZ)
                    val dx = outX - closestX
                    val dz = outZ - closestZ
                    val distSq = dx * dx + dz * dz
                    if (distSq < radiusSq) {
                        val dist = kotlin.math.sqrt(distSq)
                        if (dist > 0.0001f) {
                            val push = radius - dist
                            outX += (dx / dist) * push
                            outZ += (dz / dist) * push
                        } else {
                            val leftPen = abs(outX - boxMinX)
                            val rightPen = abs(boxMaxX - outX)
                            val topPen = abs(outZ - boxMinZ)
                            val botPen = abs(boxMaxZ - outZ)
                            when (minOf(leftPen, rightPen, topPen, botPen)) {
                                leftPen -> outX = boxMinX - radius
                                rightPen -> outX = boxMaxX + radius
                                topPen -> outZ = boxMinZ - radius
                                else -> outZ = boxMaxZ + radius
                            }
                        }
                    }
                }
            }
        }
        out[0] = outX
        out[1] = outZ
    }

    fun hasLineOfSight(x1: Float, z1: Float, x2: Float, z2: Float): Boolean {
        val diffX = x2 - x1
        val diffZ = z2 - z1
        val distSq = diffX * diffX + diffZ * diffZ
        if (distSq < 0.0025f) return true
        val dist = kotlin.math.sqrt(distSq)
        val steps = max(4, (dist / 0.45f).roundToInt())
        val dx = diffX / steps
        val dz = diffZ / steps
        var cx = x1
        var cz = z1
        for (i in 1 until steps) {
            cx += dx
            cz += dz
            if (isSolid(worldToCol(cx), worldToRow(cz))) return false
        }
        return true
    }

    fun findNextStep(start: GridCell, goal: GridCell): GridCell? {
        if (start == goal) return goal
        val stamp = ++bfsStamp
        if (bfsStamp == Int.MAX_VALUE) {
            bfsVisited.fill(0)
            bfsStamp = 1
        }
        val startIdx = start.row * cols + start.col
        val goalIdx = goal.row * cols + goal.col

        var head = 0
        var tail = 0
        bfsVisited[startIdx] = stamp
        bfsParent[startIdx] = -1
        bfsQueue[tail++] = startIdx

        val dirs = cardinalDirs
        var found = false
        while (head < tail) {
            val curr = bfsQueue[head++]
            if (curr == goalIdx) {
                found = true
                break
            }
            val r = curr / cols
            val c = curr % cols
            for (d in 0 until 4) {
                val nr = r + dirs[d * 2 + 1]
                val nc = c + dirs[d * 2]
                if (nr in 0 until rows && nc in 0 until cols && !isSolid(nc, nr)) {
                    val nIdx = nr * cols + nc
                    if (bfsVisited[nIdx] != stamp) {
                        bfsVisited[nIdx] = stamp
                        bfsParent[nIdx] = curr
                        bfsQueue[tail++] = nIdx
                    }
                }
            }
        }
        if (!found) return null

        var step = goalIdx
        while (bfsParent[step] != -1 && bfsParent[step] != startIdx) {
            step = bfsParent[step]
        }
        return GridCell(col = step % cols, row = step / cols)
    }

    fun pickRandomOpenFarFrom(avoidX: Float, avoidZ: Float, minDist: Float, seedRandom: Random): GridCell {
        val count = openCells.size
        if (count == 0) return GridCell(1, 1)
        val minDistSq = minDist * minDist
        // Fast random probe first to avoid allocating a filtered list on patrol changes
        repeat(12) {
            val candidate = openCells[seedRandom.nextInt(count)]
            val dx = cellCenterX(candidate.col) - avoidX
            val dz = cellCenterZ(candidate.row) - avoidZ
            if (dx * dx + dz * dz >= minDistSq) return candidate
        }
        return openCells[seedRandom.nextInt(count)]
    }
}
