package com.jianzhuomian.quiz

import com.jianzhuomian.core.License
import com.jianzhuomian.core.Pro
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExpiryTest {
    private val day = 86400_000L
    private val now = 1_800_000_000_000L
    private fun info(exp: Long, plan: String = "family") = License.Info("D", plan, emptySet(), now - 30 * day, exp)

    @Test fun farFromExpiryNoReminder() = assertNull(Pro.expiryMessage(License.Check.Valid(info(now + 10 * day)), now))
    @Test fun threeDaysLeft() = assertEquals("会员还剩 3 天", Pro.expiryMessage(License.Check.Valid(info(now + 3 * day)), now)!!.first)
    @Test fun lastDay() = assertEquals("会员明天到期", Pro.expiryMessage(License.Check.Valid(info(now + 2 * 3600_000L)), now)!!.first)
    @Test fun justExpired() = assertEquals("会员已到期", Pro.expiryMessage(License.Check.Expired(info(now - day)), now)!!.first)
    @Test fun longExpiredSilent() = assertNull(Pro.expiryMessage(License.Check.Expired(info(now - 8 * day)), now))
    @Test fun revokedSilent() = assertNull(Pro.expiryMessage(License.Check.Valid(info(now + day, "revoked")), now))
    @Test fun noLicenseSilent() = assertNull(Pro.expiryMessage(License.Check.None, now))
}
