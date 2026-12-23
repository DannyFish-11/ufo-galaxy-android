package com.wangzan101.mika.calls

import androidx.annotation.StringRes
import com.wangzan101.mika.R
import com.wangzan101.mika.core.calls.PhoneCallScene

/**
 * 各类外拨电话里对方常问的事。拨号任务带着类别时(套用了带类别的通话模板)在通话提示词里加一行,
 * Mika 先想好怎么答;机主没给的信息照实说不确定或回头确认,不编。提示词只分中文和英文两份(和 [CallPolicy.prompt] 一样),
 * 界面上的类别名走字符串资源。
 */
internal object CallScenes {
    private val zh = mapOf(
        PhoneCallScene.Restaurant to "几位、哪天几点到、包间还是大厅、有没有忌口、是否要定金或最低消费",
        PhoneCallScene.Salon to "做什么项目、指定哪位、几点到、以前来过没有",
        PhoneCallScene.Hotel to "订单号或预订人姓名、入住和离店日期、房型、改期或取消是否收费",
        PhoneCallScene.Delivery to "单号、收件地址、收件人和电话、什么时候有人、能否放快递柜或驿站",
        PhoneCallScene.Clinic to "看什么、初诊还是复诊、哪天方便、要不要直接约上",
        PhoneCallScene.Cancellation to "账号或注册手机号、为什么取消、会提出挽留优惠、退款方式",
        PhoneCallScene.Repair to "具体地址和房号、什么问题、什么时候方便上门、上门费和材料费",
        PhoneCallScene.CarService to "车牌、车型、里程、做哪些项目、几点到店、要不要取送车",
    )
    private val en = mapOf(
        PhoneCallScene.Restaurant to "party size, date and arrival time, private room or main hall, dietary needs, deposit or minimum spend",
        PhoneCallScene.Salon to "which service, a preferred stylist, arrival time, whether you have been there before",
        PhoneCallScene.Hotel to "booking number or guest name, check-in and check-out dates, room type, fees for changing or cancelling",
        PhoneCallScene.Delivery to "tracking number, delivery address, recipient name and phone, when someone is home, whether a locker or pickup point is fine",
        PhoneCallScene.Clinic to "what the visit is for, first or follow-up visit, which day suits, whether to book right away",
        PhoneCallScene.Cancellation to "account or registered phone number, the reason for cancelling, a retention offer, how a refund is paid",
        PhoneCallScene.Repair to "exact address and unit, what the problem is, when someone can be home, call-out and parts fees",
        PhoneCallScene.CarService to "plate number, car model, mileage, which services, arrival time, whether pick-up and drop-off is needed",
    )

    fun commonAsksZh(scene: PhoneCallScene): String =
        "这类电话对方常会问：${zh.getValue(scene)}。先想好怎么答；目标、背景里没有的信息不要编，照实说不确定或回头确认。"

    fun commonAsksEn(scene: PhoneCallScene): String =
        "On this kind of call the other party often asks about: ${en.getValue(scene)}. Have answers ready; never invent details " +
            "that are not in the goal or background, and say you are not sure or will confirm later instead."

    @StringRes fun label(scene: PhoneCallScene): Int = when (scene) {
        PhoneCallScene.Restaurant -> R.string.call_scene_restaurant
        PhoneCallScene.Salon -> R.string.call_scene_salon
        PhoneCallScene.Hotel -> R.string.call_scene_hotel
        PhoneCallScene.Delivery -> R.string.call_scene_delivery
        PhoneCallScene.Clinic -> R.string.call_scene_clinic
        PhoneCallScene.Cancellation -> R.string.call_scene_cancellation
        PhoneCallScene.Repair -> R.string.call_scene_repair
        PhoneCallScene.CarService -> R.string.call_scene_car_service
    }
}
