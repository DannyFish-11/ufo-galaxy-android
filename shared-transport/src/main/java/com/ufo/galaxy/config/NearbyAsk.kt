package com.ufo.galaxy.config

import java.security.SecureRandom
import java.util.Base64

/** 同一个局域网里不用码请求接入时,本机自己出的那串随机数。令牌只交给拿得出它的那一台。 */
object NearbyAsk {
    fun secret(): String = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(24).also(SecureRandom()::nextBytes))
}
