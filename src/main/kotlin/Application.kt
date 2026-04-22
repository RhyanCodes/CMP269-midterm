package com.example

import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import io.ktor.server.application.*
import io.ktor.server.engine.*
import io.ktor.server.netty.*
import io.ktor.server.plugins.contentnegotiation.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.server.http.content.*
import kotlinx.serialization.Serializable
import com.google.zxing.BarcodeFormat
import com.google.zxing.client.j2se.MatrixToImageWriter
import com.google.zxing.qrcode.QRCodeWriter
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.Base64
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import javax.imageio.ImageIO

// 1. DATA MODELING (Kotlin Fundamentals)
@Serializable
data class Student(
    val id: String,
    val name: String,
    val major: String?, // Nullable as per requirements
    val accessLevel: Int
)

private const val QR_SIZE = 300
private const val QR_SECRET = "CMP269-LEHMAN"

fun main() {
    // 2. THREAD-SAFE DATABASE
    val studentDb = ConcurrentHashMap<String, Student>().apply {
        put("12345", Student("12345", "Alice Smith", "Computer Science", 5))
        put("67890", Student("67890", "Bob Jones", null, 3)) // Will test Elvis operator
    }

    embeddedServer(Netty, port = 8080) {
      module(studentDb)
    }.start(wait = true)
}

fun Application.module(studentDb: ConcurrentHashMap<String, Student>) {

    // 3. CONTENT NEGOTIATION (JSON API)
    install(ContentNegotiation) {
        json()
    }

    routing {
        // A. STATIC PORTAL
        staticResources("/", "static")

        // B. STUDENT API (Path Parameters & Null Safety)
        get("/api/student/{id}") {
            val id = call.parameters["id"]?.trim()
            if (id.isNullOrEmpty()) {
                call.respond(HttpStatusCode.BadRequest, "Missing student id")
                return@get
            }

            val student = studentDb[id]
            if (student == null) {
                call.respond(HttpStatusCode.NotFound, "Student not found")
                return@get
            }

            val safeStudent = student.copy(major = student.major ?: "Undecided")
            call.respond(safeStudent)
        }

        // C. QR GENERATOR (Query Parameters & Image Response)
        get("/generate-id") {
          val sid = call.request.queryParameters["sid"]?.trim()
          if (sid.isNullOrEmpty()) {
            call.respond(HttpStatusCode.BadRequest, "Missing sid query parameter")
            return@get
          }

          val student = studentDb[sid]
          if (student == null) {
            call.respond(HttpStatusCode.NotFound, "Student not found")
            return@get
          }

          val major = student.major ?: "Undecided"
          val payload = buildString {
            append("id=").append(encryptValue(student.id))
            append(";access=").append(encryptValue(student.accessLevel.toString()))
            append(";name=").append(student.name)
            append(";major=").append(major)
          }

          val pngBytes = generateQrPngBytes(payload)
          call.respondBytes(pngBytes, ContentType.Image.PNG)
        }
    }
}

    private fun encryptValue(value: String): String {
      val keyBytes = QR_SECRET.toByteArray(StandardCharsets.UTF_8)
      val valueBytes = value.toByteArray(StandardCharsets.UTF_8)
      val encrypted = ByteArray(valueBytes.size)
      for (i in valueBytes.indices) {
        encrypted[i] = (valueBytes[i].toInt() xor keyBytes[i % keyBytes.size].toInt()).toByte()
      }
      return Base64.getUrlEncoder().withoutPadding().encodeToString(encrypted)
    }

    private fun generateQrPngBytes(payload: String): ByteArray {
      val qrCodeWriter = QRCodeWriter()
      val bitMatrix = qrCodeWriter.encode(payload, BarcodeFormat.QR_CODE, QR_SIZE, QR_SIZE)
      val image = MatrixToImageWriter.toBufferedImage(bitMatrix)
      overlayLogoIfPresent(image)

      val outputStream = ByteArrayOutputStream()
      ImageIO.write(image, "PNG", outputStream)
      return outputStream.toByteArray()
    }

    private fun overlayLogoIfPresent(image: BufferedImage) {
      val logoStream = Thread.currentThread().contextClassLoader
        .getResourceAsStream("static/lehman-bolt.png")
        ?: return

      logoStream.use {
        val logo = ImageIO.read(it) ?: return
        val graphics = image.createGraphics()
        graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)

        val logoSize = (image.width * 0.22).toInt().coerceAtLeast(32)
        val x = (image.width - logoSize) / 2
        val y = (image.height - logoSize) / 2

        graphics.color = java.awt.Color.WHITE
        graphics.fillRoundRect(x - 6, y - 6, logoSize + 12, logoSize + 12, 16, 16)
        graphics.drawImage(logo, x, y, logoSize, logoSize, null)
        graphics.dispose()
      }
    }
