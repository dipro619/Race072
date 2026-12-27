package com.rainline.racer.engine

import kotlin.math.cos
import kotlin.math.sin

/**
 * Column-major 4x4 transform with in-place post-multiplication, so posing the scene allocates nothing
 * per frame. Read it as "translate, then rotate, then scale" from left to right.
 */
class Transform {
    val m = FloatArray(16)
    private val scratch = FloatArray(16)
    private val operand = FloatArray(16)

    init {
        identity()
    }

    fun identity(): Transform {
        m.fill(0f)
        m[0] = 1f
        m[5] = 1f
        m[10] = 1f
        m[15] = 1f
        return this
    }

    fun set(other: Transform): Transform {
        other.m.copyInto(m)
        return this
    }

    fun translate(x: Float, y: Float, z: Float): Transform {
        for (r in 0..3) m[12 + r] += m[r] * x + m[4 + r] * y + m[8 + r] * z
        return this
    }

    fun scale(x: Float, y: Float, z: Float): Transform {
        for (r in 0..3) {
            m[r] *= x
            m[4 + r] *= y
            m[8 + r] *= z
        }
        return this
    }

    fun rotateX(a: Float): Transform {
        loadIdentity(operand)
        operand[5] = cos(a)
        operand[6] = sin(a)
        operand[9] = -sin(a)
        operand[10] = cos(a)
        return multiply(operand)
    }

    fun rotateY(a: Float): Transform {
        loadIdentity(operand)
        operand[0] = cos(a)
        operand[2] = -sin(a)
        operand[8] = sin(a)
        operand[10] = cos(a)
        return multiply(operand)
    }

    fun rotateZ(a: Float): Transform {
        loadIdentity(operand)
        operand[0] = cos(a)
        operand[1] = sin(a)
        operand[4] = -sin(a)
        operand[5] = cos(a)
        return multiply(operand)
    }

    fun multiply(b: FloatArray): Transform {
        for (c in 0..3) {
            for (r in 0..3) {
                scratch[c * 4 + r] = m[r] * b[c * 4] + m[4 + r] * b[c * 4 + 1] + m[8 + r] * b[c * 4 + 2] + m[12 + r] * b[c * 4 + 3]
            }
        }
        scratch.copyInto(m)
        return this
    }

    private fun loadIdentity(a: FloatArray) {
        a.fill(0f)
        a[0] = 1f
        a[5] = 1f
        a[10] = 1f
        a[15] = 1f
    }
}
