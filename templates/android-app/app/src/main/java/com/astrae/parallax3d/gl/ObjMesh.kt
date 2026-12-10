package com.astrae.parallax3d.gl

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES30
import java.io.BufferedReader
import java.io.InputStreamReader
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Interleaved VBO mesh (pos3 + normal3 + uv2 = 8 floats / 32 bytes per vertex).
 * Loads Blender 5.3 triangulated OBJ exports or builds a runtime 3D relief mesh
 * directly from a Nano Banana 3 hero RGBA + depth map pair for custom on-device scenes.
 */
class ObjMesh private constructor(
    private val vboId: Int,
    val vertexCount: Int
) {
    fun draw(posLoc: Int, normalLoc: Int, uvLoc: Int) {
        if (vboId == 0 || vertexCount == 0) return
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vboId)
        val stride = 8 * 4
        if (posLoc >= 0) {
            GLES30.glEnableVertexAttribArray(posLoc)
            GLES30.glVertexAttribPointer(posLoc, 3, GLES30.GL_FLOAT, false, stride, 0)
        }
        if (normalLoc >= 0) {
            GLES30.glEnableVertexAttribArray(normalLoc)
            GLES30.glVertexAttribPointer(normalLoc, 3, GLES30.GL_FLOAT, false, stride, 3 * 4)
        }
        if (uvLoc >= 0) {
            GLES30.glEnableVertexAttribArray(uvLoc)
            GLES30.glVertexAttribPointer(uvLoc, 2, GLES30.GL_FLOAT, false, stride, 6 * 4)
        }
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, vertexCount)
        if (posLoc >= 0) GLES30.glDisableVertexAttribArray(posLoc)
        if (normalLoc >= 0) GLES30.glDisableVertexAttribArray(normalLoc)
        if (uvLoc >= 0) GLES30.glDisableVertexAttribArray(uvLoc)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    fun release() {
        if (vboId != 0) {
            GLES30.glDeleteBuffers(1, intArrayOf(vboId), 0)
        }
    }

    companion object {
        private fun uploadInterleaved(data: FloatArray): ObjMesh {
            val ids = IntArray(1)
            GLES30.glGenBuffers(1, ids, 0)
            val vbo = ids[0]
            val buf = ByteBuffer.allocateDirect(data.size * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()
                .put(data)
            buf.position(0)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, data.size * 4, buf, GLES30.GL_STATIC_DRAW)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
            return ObjMesh(vbo, data.size / 8)
        }

        fun createQuad(width: Float, height: Float): ObjMesh {
            val hw = width * 0.5f
            val hh = height * 0.5f
            // UV matches Blender convention: (0,0)=bottom-left, (1,1)=top-right
            val data = floatArrayOf(
                -hw, -hh, 0f, 0f, 0f, 1f, 0f, 0f,
                 hw, -hh, 0f, 0f, 0f, 1f, 1f, 0f,
                 hw,  hh, 0f, 0f, 0f, 1f, 1f, 1f,
                -hw, -hh, 0f, 0f, 0f, 1f, 0f, 0f,
                 hw,  hh, 0f, 0f, 0f, 1f, 1f, 1f,
                -hw,  hh, 0f, 0f, 0f, 1f, 0f, 1f
            )
            return uploadInterleaved(data)
        }

        fun loadFromAsset(context: Context, assetPath: String): ObjMesh {
            val positions = ArrayList<Float>(16384)
            val normals = ArrayList<Float>(16384)
            val uvs = ArrayList<Float>(10240)
            val out = ArrayList<Float>(65536)

            context.assets.open(assetPath).use { input ->
                BufferedReader(InputStreamReader(input)).use { br ->
                    var line = br.readLine()
                    while (line != null) {
                        val trimmed = line.trim()
                        if (trimmed.startsWith("v ")) {
                            val p = trimmed.split(' ')
                            var idx = 1
                            val vals = FloatArray(3)
                            var c = 0
                            while (idx < p.size && c < 3) {
                                if (p[idx].isNotEmpty()) vals[c++] = p[idx].toFloat()
                                idx++
                            }
                            positions.add(vals[0]); positions.add(vals[1]); positions.add(vals[2])
                        } else if (trimmed.startsWith("vn ")) {
                            val p = trimmed.split(' ')
                            var idx = 1
                            val vals = FloatArray(3)
                            var c = 0
                            while (idx < p.size && c < 3) {
                                if (p[idx].isNotEmpty()) vals[c++] = p[idx].toFloat()
                                idx++
                            }
                            normals.add(vals[0]); normals.add(vals[1]); normals.add(vals[2])
                        } else if (trimmed.startsWith("vt ")) {
                            val p = trimmed.split(' ')
                            var idx = 1
                            val vals = FloatArray(2)
                            var c = 0
                            while (idx < p.size && c < 2) {
                                if (p[idx].isNotEmpty()) vals[c++] = p[idx].toFloat()
                                idx++
                            }
                            uvs.add(vals[0]); uvs.add(vals[1])
                        } else if (trimmed.startsWith("f ")) {
                            val tokens = trimmed.substring(2).trim().split(Regex("\\s+"))
                            if (tokens.size >= 3) {
                                // Fan-triangulate if polygon has >3 verts
                                for (k in 1 until tokens.size - 1) {
                                    emitFaceVertex(tokens[0], positions, normals, uvs, out)
                                    emitFaceVertex(tokens[k], positions, normals, uvs, out)
                                    emitFaceVertex(tokens[k + 1], positions, normals, uvs, out)
                                }
                            }
                        }
                        line = br.readLine()
                    }
                }
            }

            val arr = FloatArray(out.size)
            for (i in out.indices) arr[i] = out[i]
            return uploadInterleaved(arr)
        }

        private fun emitFaceVertex(
            token: String,
            pos: List<Float>,
            nrm: List<Float>,
            uvs: List<Float>,
            out: MutableList<Float>
        ) {
            val parts = token.split('/')
            val vi = (parts[0].toInt() - 1) * 3
            val ti = if (parts.size > 1 && parts[1].isNotEmpty()) (parts[1].toInt() - 1) * 2 else -1
            val ni = if (parts.size > 2 && parts[2].isNotEmpty()) (parts[2].toInt() - 1) * 3 else -1

            out.add(pos[vi]); out.add(pos[vi + 1]); out.add(pos[vi + 2])
            if (ni >= 0 && ni + 2 < nrm.size) {
                out.add(nrm[ni]); out.add(nrm[ni + 1]); out.add(nrm[ni + 2])
            } else {
                out.add(0f); out.add(0f); out.add(1f)
            }
            if (ti >= 0 && ti + 1 < uvs.size) {
                out.add(uvs[ti]); out.add(uvs[ti + 1])
            } else {
                out.add(0f); out.add(0f)
            }
        }

        /**
         * Build a smooth, edge-dilated 3D relief mesh directly on Android from a custom
         * Nano Banana 3 hero RGBA bitmap + grayscale depth map bitmap.
         */
        fun buildReliefFromBitmaps(
            hero: Bitmap,
            depth: Bitmap?,
            gridW: Int = 72,
            gridH: Int = 96,
            reliefDepth: Float = 0.24f
        ): ObjMesh {
            val vw = gridW + 1
            val vh = gridH + 1
            val alpha = FloatArray(vw * vh)
            val zGrid = FloatArray(vw * vh)
            val valid = BooleanArray(vw * vh)

            val hw = hero.width
            val hh = hero.height
            val dw = depth?.width ?: 1
            val dh = depth?.height ?: 1

            for (iy in 0 until vh) {
                // iy=0 -> bottom (Blender v=0), bitmap y = hh-1
                val v = iy.toFloat() / gridH
                val byH = ((1f - v) * (hh - 1)).toInt().coerceIn(0, hh - 1)
                val byD = ((1f - v) * (dh - 1)).toInt().coerceIn(0, dh - 1)
                for (ix in 0 until vw) {
                    val u = ix.toFloat() / gridW
                    val bxH = (u * (hw - 1)).toInt().coerceIn(0, hw - 1)
                    val bxD = (u * (dw - 1)).toInt().coerceIn(0, dw - 1)
                    val pH = hero.getPixel(bxH, byH)
                    val a = ((pH ushr 24) and 0xFF) / 255f
                    val idx = iy * vw + ix
                    alpha[idx] = a
                    val dVal = if (depth != null) {
                        val pD = depth.getPixel(bxD, byD)
                        (((pD shr 16) and 0xFF) * 0.299f +
                            ((pD shr 8) and 0xFF) * 0.587f +
                            (pD and 0xFF) * 0.114f) / 255f
                    } else {
                        0.6f
                    }
                    zGrid[idx] = dVal
                    valid[idx] = a > 0.12f && (depth == null || dVal > 0.04f)
                }
            }

            // Dilate foreground depth into transparent margin to avoid edge cliff artifacts
            val nextZ = zGrid.copyOf()
            val nextV = valid.copyOf()
            repeat(10) {
                for (iy in 0 until vh) {
                    for (ix in 0 until vw) {
                        val idx = iy * vw + ix
                        if (valid[idx]) continue
                        var sum = 0f
                        var cnt = 0
                        for (dy in -1..1) {
                            val ny = iy + dy
                            if (ny !in 0 until vh) continue
                            for (dx in -1..1) {
                                val nx = ix + dx
                                if (nx !in 0 until vw) continue
                                val nIdx = ny * vw + nx
                                if (valid[nIdx]) {
                                    sum += zGrid[nIdx]
                                    cnt++
                                }
                            }
                        }
                        if (cnt > 0) {
                            nextZ[idx] = sum / cnt
                            nextV[idx] = true
                        }
                    }
                }
                System.arraycopy(nextZ, 0, zGrid, 0, zGrid.size)
                System.arraycopy(nextV, 0, valid, 0, valid.size)
            }

            // 3x3 box blur x3 for velvety relief curvature
            repeat(3) {
                for (iy in 0 until vh) {
                    for (ix in 0 until vw) {
                        var sum = 0f
                        var cnt = 0
                        for (dy in -1..1) {
                            val ny = (iy + dy).coerceIn(0, vh - 1)
                            for (dx in -1..1) {
                                val nx = (ix + dx).coerceIn(0, vw - 1)
                                sum += zGrid[ny * vw + nx]
                                cnt++
                            }
                        }
                        nextZ[iy * vw + ix] = sum / cnt
                    }
                }
                System.arraycopy(nextZ, 0, zGrid, 0, zGrid.size)
            }

            val aspect = hw.toFloat() / max(1, hh).toFloat()
            val planeH = 2.0f
            val planeW = planeH * aspect

            // Compute smooth vertex normals from heightfield gradient
            val nrmX = FloatArray(vw * vh)
            val nrmY = FloatArray(vw * vh)
            val nrmZ = FloatArray(vw * vh)
            val dxStep = planeW / gridW
            val dyStep = planeH / gridH
            for (iy in 0 until vh) {
                val ym = max(0, iy - 1)
                val yp = min(vh - 1, iy + 1)
                for (ix in 0 until vw) {
                    val xm = max(0, ix - 1)
                    val xp = min(vw - 1, ix + 1)
                    val dzdx = (zGrid[iy * vw + xp] - zGrid[iy * vw + xm]) * reliefDepth / (2f * dxStep)
                    val dzdy = (zGrid[yp * vw + ix] - zGrid[ym * vw + ix]) * reliefDepth / (2f * dyStep)
                    var nx = -dzdx
                    var ny = -dzdy
                    var nz = 1f
                    val len = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-5f)
                    nx /= len; ny /= len; nz /= len
                    val idx = iy * vw + ix
                    nrmX[idx] = nx; nrmY[idx] = ny; nrmZ[idx] = nz
                }
            }

            val out = ArrayList<Float>(gridW * gridH * 6 * 8 / 2)
            fun emit(iy: Int, ix: Int) {
                val idx = iy * vw + ix
                val u = ix.toFloat() / gridW
                val v = iy.toFloat() / gridH
                out.add((u - 0.5f) * planeW)
                out.add((v - 0.5f) * planeH)
                out.add((0.12f + 0.88f * zGrid[idx]) * reliefDepth)
                out.add(nrmX[idx]); out.add(nrmY[idx]); out.add(nrmZ[idx])
                out.add(u); out.add(v)
            }

            for (iy in 0 until gridH) {
                for (ix in 0 until gridW) {
                    val a00 = alpha[iy * vw + ix]
                    val a10 = alpha[iy * vw + ix + 1]
                    val a11 = alpha[(iy + 1) * vw + ix + 1]
                    val a01 = alpha[(iy + 1) * vw + ix]
                    if (a00 < 0.01f && a10 < 0.01f && a11 < 0.01f && a01 < 0.01f) continue
                    emit(iy, ix); emit(iy, ix + 1); emit(iy + 1, ix + 1)
                    emit(iy, ix); emit(iy + 1, ix + 1); emit(iy + 1, ix)
                }
            }

            val arr = FloatArray(out.size)
            for (i in out.indices) arr[i] = out[i]
            return uploadInterleaved(arr)
        }
    }
}
