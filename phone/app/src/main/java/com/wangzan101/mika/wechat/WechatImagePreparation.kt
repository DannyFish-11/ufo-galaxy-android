package com.wangzan101.mika.wechat

import com.wangzan101.mika.channel.PreparedInboundImage
import com.wangzan101.mika.channel.prepareInboundImage
import com.wangzan101.mika.core.cap.wechat.WechatDownloadedImage

internal fun prepareWechatImage(image: WechatDownloadedImage): PreparedWechatImage =
    prepareInboundImage(image.bytes, image.extension)
