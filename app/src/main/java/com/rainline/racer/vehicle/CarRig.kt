package com.rainline.racer.vehicle

import com.rainline.racer.engine.SceneContext
import com.rainline.racer.engine.Transform
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/** Poses the car: wheel spin and steer, body roll, brake dive, engine shake and brake lights. */
class CarRig(private val context: SceneContext, val model: CarModel) {
    private val pose = Transform()

    /** Car position and heading on the road, -Z forward. Shared with [CarEffects]. */
    val ground = Transform()

    /** [ground] plus pitch and roll, for anything bolted to the bodywork. */
    val chassis = Transform()

    fun update(car: PlayerVehicle, time: Float) {
        ground.identity().translate(car.x, 0f, 0f).rotateY(-car.yaw)
        // Models face +Z, the game drives towards -Z.
        context.place(model.root, pose.set(ground).rotateY(PI.toFloat()))

        val shake = sin(time * 47f) * 0.0016f * min(1f, car.speed / 40f) + sin(time * 5.3f) * 0.003f
        if (model.body != model.root) {
            context.place(model.body, pose.identity().translate(0f, shake, 0f).rotateX(car.pitch).rotateZ(-car.roll))
        }
        for (wheel in model.wheels) {
            pose.identity()
                .translate(wheel.x, wheel.y, wheel.z)
                .rotateY(if (wheel.front) -car.steer * MAX_STEER else 0f)
                .rotateX(car.wheelAngle)
            wheel.rest?.let(pose::multiply)
            context.place(wheel.entity, pose)
        }
        chassis.set(ground).rotateX(-car.pitch).rotateZ(car.roll)
        model.setBrakeLight(car.brake)
    }

    private companion object {
        const val MAX_STEER = 0.36f
    }
}
