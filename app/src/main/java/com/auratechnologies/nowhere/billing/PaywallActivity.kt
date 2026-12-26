package com.auratechnologies.nowhere.billing

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.IntentCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.android.billingclient.api.BillingClient.BillingResponseCode
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.ProductDetails

class PaywallActivity : AppCompatActivity(), BillingManager.Listener {

    private lateinit var statusText: TextView
    private lateinit var monthlyButton: Button
    private lateinit var yearlyButton: Button

    private var productDetails: ProductDetails? = null
    private var loadingPlans = false
    private var navigated = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (BillingManager.get().isPro) {
            proceedToTarget()
            return
        }

        buildUi()
        loadPlans()
    }

    override fun onStart() {
        super.onStart()
        if (navigated || isFinishing) return
        val billing = BillingManager.get()
        billing.addListener(this)
        // 화면이 멈춰 있는 동안 Pro가 되었을 수 있음
        if (billing.isPro) {
            proceedToTarget()
            return
        }
        // 연결 전에 열려 요금제를 못 불러왔다면 다시 시도
        if (productDetails == null) loadPlans()
    }

    override fun onStop() {
        BillingManager.get().removeListener(this)
        super.onStop()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun label(value: String, size: Float, color: Int, bold: Boolean, top: Int) =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            setLineSpacing(0f, 1.2f)
            if (bold) typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(top), 0, 0)
        }

    private fun button(value: String, primary: Boolean, onClick: () -> Unit) = Button(this).apply {
        text = value
        textSize = 17f
        isAllCaps = false
        typeface = Typeface.DEFAULT_BOLD
        stateListAnimator = null
        minHeight = dp(56)
        val fill = rounded(if (primary) INK else SOFT, 18)
        background = RippleDrawable(ColorStateList.valueOf(0x33808080), fill, null)
        val color = if (primary) Color.WHITE else INK
        setTextColor(
            ColorStateList(
                arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
                intArrayOf((color and 0xFFFFFF) or 0x80000000.toInt(), color)
            )
        )
        setOnClickListener { onClick() }
    }

    private fun LinearLayout.addSpaced(view: View, top: Int) = addView(
        view,
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(top) }
    )

    private fun buildUi() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(32))
        }

        container.addView(
            TextView(this).apply {
                text = "닫기"
                textSize = 17f
                setTextColor(BLUE)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER_VERTICAL
                minHeight = dp(48)
                minWidth = dp(48)
                setOnClickListener { finish() }
            },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        container.addView(label("NOWHERE Pro", 30f, INK, true, 12))
        container.addView(label("지금까지 쌓인 기록도 바로 볼 수 있어요.", 17f, SUB, false, 4))

        listOf(
            "시간순 기록" to "언제 어디로 움직였고 어디서 찍었는지 하루를 이어서 봐요.",
            "보고서" to "지도와 사진, 위치 기록을 PDF 한 부로 만들어요.",
            "기록 지우기" to "날짜를 골라 위치와 사진을 지워요."
        ).forEach { (title, body) ->
            container.addView(label(title, 18f, INK, true, 22))
            container.addView(label(body, 16f, SUB, false, 2))
        }

        statusText = label("구독 정보를 불러오는 중이에요.", 16f, INK, false, 28)
        container.addView(statusText)

        monthlyButton = button("월간 구독", true) { purchase(BillingConstants.PLAN_MONTHLY) }
        monthlyButton.isEnabled = false
        container.addSpaced(monthlyButton, 16)

        yearlyButton = button("연간 구독", true) { purchase(BillingConstants.PLAN_YEARLY) }
        yearlyButton.isEnabled = false
        container.addSpaced(yearlyButton, 10)

        container.addSpaced(button("구매 복원", false) {
            BillingManager.get().refresh { pro, verified ->
                if (pro || isFinishing) return@refresh
                val message = if (verified) {
                    "복원할 구독이 없어요."
                } else {
                    "Google Play에 연결할 수 없어요."
                }
                Toast.makeText(this@PaywallActivity, message, Toast.LENGTH_SHORT).show()
            }
        }, 24)

        container.addSpaced(button("구독 관리", false) { ProGate.openSubscriptions(this) }, 10)

        container.addView(
            label(
                "구독은 Google Play 계정으로 결제되며, 해지하지 않으면 자동 갱신됩니다. 언제든지 Google Play에서 해지할 수 있습니다.",
                14f, SUB, false, 20
            )
        )

        val scrollView = ScrollView(this).apply {
            setBackgroundColor(Color.WHITE)
            addView(container)
        }
        // targetSdk 35+ 기기는 edge-to-edge가 강제되므로 상태바/내비게이션바 영역만큼 띄운다
        ViewCompat.setOnApplyWindowInsetsListener(scrollView) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        setContentView(scrollView)
    }

    private fun loadPlans() {
        if (loadingPlans || productDetails != null) return
        loadingPlans = true
        BillingManager.get().queryPlans { result, details ->
            // 콜백은 메인 스레드에서 호출됨
            loadingPlans = false
            if (isFinishing || isDestroyed) return@queryPlans
            if (result.responseCode != BillingResponseCode.OK || details == null) {
                statusText.text = when (result.responseCode) {
                    BillingResponseCode.BILLING_UNAVAILABLE ->
                        "이 기기에서는 Google Play 결제를 사용할 수 없어요."
                    BillingResponseCode.SERVICE_DISCONNECTED,
                    BillingResponseCode.SERVICE_UNAVAILABLE ->
                        "Google Play에 연결할 수 없어요."
                    else ->
                        "구독 정보를 불러올 수 없어요. 잠시 뒤 다시 시도해 주세요."
                }
                return@queryPlans
            }

            productDetails = details
            val monthlyPrice = priceOf(details, BillingConstants.PLAN_MONTHLY)
            val yearlyPrice = priceOf(details, BillingConstants.PLAN_YEARLY)

            if (monthlyPrice != null) {
                monthlyButton.text = "월간 구독, 한 달 $monthlyPrice"
                monthlyButton.isEnabled = true
            }
            if (yearlyPrice != null) {
                yearlyButton.text = "연간 구독, 1년 $yearlyPrice"
                yearlyButton.isEnabled = true
            }

            statusText.text = if (monthlyPrice == null && yearlyPrice == null) {
                "구독 정보를 불러올 수 없어요. 잠시 뒤 다시 시도해 주세요."
            } else {
                ""
            }
            statusText.visibility = if (statusText.text.isEmpty()) View.GONE else View.VISIBLE
        }
    }

    /** 기본 요금제(offerId == null)의 마지막 가격 단계 표시 가격. */
    private fun priceOf(details: ProductDetails, basePlanId: String): String? =
        details.subscriptionOfferDetails
            ?.firstOrNull { it.basePlanId == basePlanId && it.offerId == null }
            ?.pricingPhases
            ?.pricingPhaseList
            ?.lastOrNull()
            ?.formattedPrice

    private fun purchase(basePlanId: String) {
        val details = productDetails ?: return
        val result = BillingManager.get().launchPurchase(this, details, basePlanId)
        // 실패 알림은 onPurchaseError로 한 번만 전달되므로 여기서는 토스트하지 않음
        if (result.responseCode == BillingResponseCode.ITEM_ALREADY_OWNED) {
            BillingManager.get().refresh()
        }
    }

    private fun showPurchaseError() {
        Toast.makeText(this, "결제하지 못했어요. 다시 시도해 주세요.", Toast.LENGTH_SHORT).show()
    }

    /** Pro 상태가 되면 원래 가려던 화면으로 이동하고 종료. 한 번만 실행. */
    private fun proceedToTarget() {
        if (navigated) return
        navigated = true
        val target = IntentCompat.getParcelableExtra(intent, EXTRA_TARGET_INTENT, Intent::class.java)
        if (target != null) startActivity(target)
        finish()
    }

    override fun onProChanged(isPro: Boolean) {
        if (isPro && !isFinishing) proceedToTarget()
    }

    override fun onPurchasePending() {
        if (!::statusText.isInitialized) return
        statusText.visibility = View.VISIBLE
        statusText.text = "결제를 확인하고 있어요. 끝나면 Pro가 자동으로 켜져요."
    }

    override fun onPurchaseError(result: BillingResult) {
        showPurchaseError()
    }

    override fun onConnected() {
        if (navigated || isFinishing || !::statusText.isInitialized) return
        if (productDetails == null) loadPlans()
    }

    companion object {
        const val EXTRA_TARGET_INTENT = "target_intent"

        private const val INK = 0xFF0C1C2E.toInt()
        private const val SUB = 0xFF4A5B6B.toInt()
        private const val SOFT = 0xFFEAEFF2.toInt()
        private const val BLUE = 0xFF1259C3.toInt()
    }
}
