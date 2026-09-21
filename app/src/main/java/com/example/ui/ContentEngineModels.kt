package com.example.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.InventoryItem
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class CarouselSlide(
    val slideNumber: Int,
    val heading: String,
    val text: String,
    val keyPoints: List<String> = emptyList(),
    val recommendedProducts: List<String> = emptyList(),
    val imageUri: String? = null
)

@JsonClass(generateAdapter = true)
data class CarouselResponse(
    val topicTitle: String,
    val caption: String,
    val slides: List<CarouselSlide>
)

data class SlideTheme(
    val name: String,
    val cardBg: Color,
    val textColor: Color,
    val accentColor: Color,
    val recommendedBg: Color,
    val isLight: Boolean = true
)

enum class SlideLayoutTheme(val displayName: String) {
    PHARMA_EDITORIAL("Pharma Editorial"),
    ASYMMETRIC_CARDS("Asymmetric Cards"),
    TECH_INFOGRAPHIC("Tech Infographic"),
    CLASSIC_MINIMAL("Classic Minimal")
}

enum class FlyerTemplateStyle(
    val id: String,
    val title: String,
    val subtitle: String,
    val isDark: Boolean
) {
    CAREFLUX_MASTER(
        "CAREFLUX_MASTER",
        "Careflux Master Flyer (Pixel-Perfect)",
        "Exact replica of Careflux Pharmacy 4-product promo flyer with live editor",
        false
    ),
    VIBRANT_3D_BLAST(
        "VIBRANT_3D_BLAST",
        "Vibrant 3D Promo Blast",
        "Dark radiant gradient, bold 3D headers & discount tags",
        true
    ),
    CYAN_GOLD_GLOSSY(
        "CYAN_GOLD_GLOSSY",
        "Cyan & Gold Glossy 3D",
        "Teal background, glossy frame, metallic gold emblem",
        false
    ),
    PRO_MEDICAL_GRID(
        "PRO_MEDICAL_GRID",
        "Pro Medical Grid",
        "Feature bullet points, side-by-side cards & price pills",
        false
    ),
    ECO_ORGANIC_CLEAN(
        "ECO_ORGANIC_CLEAN",
        "Eco-Organic Clean",
        "Soft pastel cards with leaf accents & signature",
        false
    ),
    MEDICAL_OUTREACH(
        "MEDICAL_OUTREACH",
        "Medical Outreach Event",
        "Anniversary & health event poster with service schedule",
        false
    )
}

enum class PromoUiMode {
    Selection,
    Configuration,
    Generating,
    Success
}

@JsonClass(generateAdapter = true)
data class PromoProductConfig(
    val id: Int = 0,
    val name: String = "",
    val subtitle: String = "",
    val price: String = "",
    val currency: String = "₦",
    val imageUri: String = "",
    val drawableResId: Int? = null,
    val bgTintHex: String = "#E8ECE0",
    val priceColorHex: String = "#1E4D2B",
    val textColorHex: String = "#0D1B2A",
    val badgeIcon: String = "droplet",
    val badgeBgHex: String = "#A1C19C",
    val isVisible: Boolean = true
)

data class PromoStudioState(
    val uiMode: PromoUiMode = PromoUiMode.Selection,
    val selectedItems: List<InventoryItem> = emptyList(),
    val priceOverrides: Map<Int, String> = emptyMap(),
    val nameOverrides: Map<Int, String> = emptyMap(),
    val dosageOverrides: Map<Int, String> = emptyMap(),
    val featureBullet1Overrides: Map<Int, String> = emptyMap(),
    val featureBullet2Overrides: Map<Int, String> = emptyMap(),
    val badgeIconOverrides: Map<Int, String> = emptyMap(),
    val templateStyle: FlyerTemplateStyle = FlyerTemplateStyle.CAREFLUX_MASTER,
    val isOfferBanner: Boolean = true,
    val products: List<PromoProductConfig> = listOf(
        PromoProductConfig(
            id = 1,
            name = "SAW\nPALMETTO",
            subtitle = "500mg",
            price = "20,000",
            currency = "₦",
            bgTintHex = "#E3EDE2",
            priceColorHex = "#276B2D",
            textColorHex = "#0D1B2A",
            badgeIcon = "leaf",
            badgeBgHex = "#AFD1A9"
        ),
        PromoProductConfig(
            id = 2,
            name = "DAILY\nIMMUNE",
            subtitle = "Vitamin C + Zinc",
            price = "8,500",
            currency = "₦",
            bgTintHex = "#FFF3E0",
            priceColorHex = "#E65100",
            textColorHex = "#0D1B2A",
            badgeIcon = "shield",
            badgeBgHex = "#FFE0B2"
        ),
        PromoProductConfig(
            id = 3,
            name = "COD LIVER\nOIL",
            subtitle = "Omega 3 1000mg",
            price = "15,000",
            currency = "₦",
            bgTintHex = "#E1F5FE",
            priceColorHex = "#0277BD",
            textColorHex = "#0D1B2A",
            badgeIcon = "droplet",
            badgeBgHex = "#B3E5FC"
        ),
        PromoProductConfig(
            id = 4,
            name = "MULTIVITAMIN\nCOMPLEX",
            subtitle = "Active Daily Boost",
            price = "12,000",
            currency = "₦",
            bgTintHex = "#F3E5F5",
            priceColorHex = "#7B1FA2",
            textColorHex = "#0D1B2A",
            badgeIcon = "star",
            badgeBgHex = "#E1BEE7"
        )
    ),
    val activeEditSection: String = "grid",
    val bgColorHex: String = "#F8F7F0",
    val showLeaves: Boolean = true,
    val leavesOpacity: Float = 0.9f,
    val leavesResId: Int = R.drawable.decorative_leaves_1785078719121,
    val pharmacyName: String = "CAREFLUX",
    val pharmacySubtitle: String = "PHARMACY",
    val pharmacySlogan: String = "Quality products. Trusted care.",
    val headerTitle: String = "TODAY'S SPECIAL OFFERS",
    val headerTitleSuffix: String = "& PROMOTIONS",
    val subheader: String = "TODAY'S SPECIAL OFFERS & PROMOTIONS",
    val topTrustText: String = "QUALITY YOU CAN TRUST, CARE YOU CAN COUNT ON.",
    val badgeEmblemText: String = "SAVE MORE LIVE BETTER ★★★",
    val footerTagline: String = "Your health, our priority. ♡",
    val trustBadge1Title: String = "100% GENUINE",
    val trustBadge1Sub: String = "Quality you can trust",
    val trustBadge2Title: String = "ASK OUR PHARMACIST",
    val trustBadge2Sub: String = "We're here to help",
    val trustBadge3Title: String = "FAST & RELIABLE\nDELIVERY",
    val trustBadge3Sub: String = "To your doorstep",
    val trustBadge4Title: String = "ORDER & CHAT",
    val trustBadge4Sub: String = "Easy on WhatsApp",
    val outreachTitle: String = "MEDICAL OUTREACH",
    val outreachSubhead: String = "Join us for a",
    val outreachOccasion: String = "1ST ANNIVERSARY",
    val outreachMessage: String = "As we celebrate our 1st Anniversary, we want to say THANK YOU to our amazing customers for your trust and support.",
    val outreachBannerRight: String = "Let's keep building a healthier community together!",
    val outreachService1: String = "BLOOD PRESSURE & PULSE CHECKS",
    val outreachService2: String = "FREE SUGAR TESTS",
    val outreachService3: String = "FREE HIV TESTING",
    val outreachService4: String = "HEPATITIS B TEST (First 100)",
    val outreachDiscount1: String = "5-10% DISCOUNT on all purchases",
    val outreachDiscount2: String = "FREE WORM MEDICINE & SUPPLEMENTS",
    val outreachDate: String = "THURSDAY, 6TH AUGUST, 2026",
    val outreachTime: String = "10:00 AM",
    val outreachLocation: String = "CAREFLUX PHARMACY, Main Station Road, Port-Harcourt",
    val promoTheme: PromoThemeStyle = PromoThemeStyle.MIDNIGHT_CYAN,
    val generatedUri: Uri? = null,
    val musicTrack: AudioTrackOption = AudioTrackOption.UPBEAT_RETAIL,
    val customAudioUri: Uri? = null,
    val videoAspectRatio: VideoAspectRatio = VideoAspectRatio.SQUARE_1_1,
    val slideDurationSeconds: Int = 15,
    val isVideoEncoding: Boolean = false,
    val videoEncodingProgress: Float = 0f,
    val generatedVideoUri: Uri? = null
)

@Composable
fun SlideContent(
    slide: CarouselSlide,
    theme: SlideTheme,
    layoutTheme: SlideLayoutTheme,
    totalSlides: Int,
    onHeadingChange: (String) -> Unit = {},
    onTextChange: (String) -> Unit = {}
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(theme.cardBg)
            .padding(24.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "CAREFLUX",
                    color = theme.accentColor,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "${slide.slideNumber}/$totalSlides",
                    color = theme.textColor.copy(alpha = 0.7f),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            // Body
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(vertical = 16.dp),
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = slide.heading,
                    color = theme.textColor,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(bottom = 12.dp)
                )
                Text(
                    text = slide.text,
                    color = theme.textColor.copy(alpha = 0.85f),
                    fontSize = 16.sp,
                    lineHeight = 22.sp,
                    modifier = Modifier.padding(bottom = 16.dp)
                )

                if (slide.keyPoints.isNotEmpty()) {
                    Column(modifier = Modifier.padding(vertical = 8.dp)) {
                        slide.keyPoints.forEach { point ->
                            Text(
                                text = "• $point",
                                color = theme.textColor,
                                fontSize = 14.sp,
                                modifier = Modifier.padding(vertical = 2.dp)
                            )
                        }
                    }
                }

                if (slide.recommendedProducts.isNotEmpty()) {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp),
                        colors = CardDefaults.cardColors(containerColor = theme.recommendedBg),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                text = "Available on CareFlux:",
                                color = theme.accentColor,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(bottom = 4.dp)
                            )
                            slide.recommendedProducts.forEach { product ->
                                Text(
                                    text = "✔ $product",
                                    color = theme.textColor,
                                    fontSize = 13.sp,
                                    modifier = Modifier.padding(vertical = 1.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Footer
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "✔ Expert Recommended",
                    color = theme.textColor.copy(alpha = 0.6f),
                    fontSize = 12.sp
                )
                Text(
                    text = "✔ Trusted Safety",
                    color = theme.textColor.copy(alpha = 0.6f),
                    fontSize = 12.sp
                )
            }
        }
    }
}
