package com.example.warrantyvault

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ReceiptDossierData(
    val receiptId: Long,
    val itemName: String,
    val storeName: String,
    val category: String,
    val price: Double,
    val purchaseDate: String,
    val expirationDate: String,
    val statusFlag: String,
    val imagePath: String
)

object DossierPdfGenerator {

    private const val PAGE_WIDTH = 595
    private const val PAGE_HEIGHT = 842
    private const val MARGIN = 36f

    fun generateAndShareDossier(
        context: Context,
        dbHelper: DatabaseHelper,
        data: ReceiptDossierData
    ): Result<File> {
        return try {
            val tasks = dbHelper.getMaintenanceTasksList(data.receiptId)
            val history = dbHelper.getServiceHistoryForReceipt(data.receiptId)

            val pdfDocument = PdfDocument()
            var pageNumber = 1
            var page = pdfDocument.startPage(
                PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create()
            )
            var canvas = page.canvas
            var y = MARGIN

            val titlePaint = Paint().apply {
                color = Color.parseColor("#0F172A")
                textSize = 20f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                isAntiAlias = true
            }

            val sectionPaint = Paint().apply {
                color = Color.parseColor("#1E3A8A")
                textSize = 14f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                isAntiAlias = true
            }

            val bodyPaint = Paint().apply {
                color = Color.parseColor("#1E293B")
                textSize = 11.5f
                isAntiAlias = true
            }

            val mutedPaint = Paint().apply {
                color = Color.parseColor("#64748B")
                textSize = 10f
                isAntiAlias = true
            }

            val dividerPaint = Paint().apply {
                color = Color.parseColor("#CBD5E1")
                strokeWidth = 1f
            }

            fun ensureSpace(neededHeight: Float) {
                if (y + neededHeight > PAGE_HEIGHT - MARGIN) {
                    pdfDocument.finishPage(page)
                    pageNumber++
                    page = pdfDocument.startPage(
                        PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create()
                    )
                    canvas = page.canvas
                    y = MARGIN
                }
            }

            fun drawWrappedText(text: String, paint: Paint, lineHeight: Float, indent: Float = 0f) {
                val maxWidth = PAGE_WIDTH - (MARGIN * 2) - indent
                val words = text.split(" ")
                var currentLine = ""

                for (word in words) {
                    val candidate = if (currentLine.isEmpty()) word else "$currentLine $word"
                    if (paint.measureText(candidate) <= maxWidth) {
                        currentLine = candidate
                    } else {
                        ensureSpace(lineHeight)
                        canvas.drawText(currentLine, MARGIN + indent, y, paint)
                        y += lineHeight
                        currentLine = word
                    }
                }
                if (currentLine.isNotEmpty()) {
                    ensureSpace(lineHeight)
                    canvas.drawText(currentLine, MARGIN + indent, y, paint)
                    y += lineHeight
                }
            }

            val generatedStamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
            canvas.drawText("WARRANTY AND SERVICE CLAIM DOSSIER", MARGIN, y, titlePaint)
            y += 18f
            canvas.drawText("Generated: $generatedStamp  |  Record #${data.receiptId}", MARGIN, y, mutedPaint)
            y += 14f
            canvas.drawLine(MARGIN, y, PAGE_WIDTH - MARGIN, y, dividerPaint)
            y += 22f

            canvas.drawText("1. Asset and Warranty Summary", MARGIN, y, sectionPaint)
            y += 18f

            val summaryLines = listOf(
                "Item Name: ${data.itemName}",
                "Store / Vendor: ${data.storeName}",
                "Category: ${data.category.ifEmpty { "General" }}",
                "Purchase Price: ${String.format(Locale.US, "$%.2f", data.price)}",
                "Purchase Date: ${data.purchaseDate.ifEmpty { "Not Recorded" }}",
                "Warranty Expiration: ${data.expirationDate}",
                "Current Status: ${data.statusFlag}"
            )
            for (line in summaryLines) {
                drawWrappedText(line, bodyPaint, 16f, 6f)
            }
            y += 10f

            val imgFile = File(data.imagePath)
            if (data.imagePath != "no_image" && imgFile.exists()) {
                val rawBitmap = BitmapFactory.decodeFile(imgFile.absolutePath)
                if (rawBitmap != null) {
                    ensureSpace(22f)
                    canvas.drawText("2. Digitized Receipt Proof", MARGIN, y, sectionPaint)
                    y += 14f

                    val maxImgWidth = PAGE_WIDTH - (MARGIN * 2)
                    val maxImgHeight = 230f
                    val scale = minOf(
                        maxImgWidth / rawBitmap.width.toFloat(),
                        maxImgHeight / rawBitmap.height.toFloat(),
                        1f
                    )
                    val drawW = (rawBitmap.width * scale).toInt().coerceAtLeast(1)
                    val drawH = (rawBitmap.height * scale).toInt().coerceAtLeast(1)

                    ensureSpace(drawH + 16f)
                    val scaledBitmap = Bitmap.createScaledBitmap(rawBitmap, drawW, drawH, true)
                    canvas.drawBitmap(scaledBitmap, MARGIN, y, null)
                    if (scaledBitmap != rawBitmap) scaledBitmap.recycle()
                    rawBitmap.recycle()
                    y += drawH + 18f
                }
            }

            ensureSpace(24f)
            canvas.drawText("3. Maintenance Playbooks and Checklists", MARGIN, y, sectionPaint)
            y += 18f

            if (tasks.isEmpty()) {
                drawWrappedText("No maintenance playbooks configured for this item.", mutedPaint, 15f, 6f)
                y += 8f
            } else {
                for (task in tasks) {
                    drawWrappedText(
                        "- ${task.title} (Every ${task.intervalDays} days - Next Due: ${task.nextDueDate})",
                        bodyPaint,
                        16f,
                        6f
                    )
                    if (task.manualNotes.isNotEmpty()) {
                        drawWrappedText("Notes / Part Ref: ${task.manualNotes}", mutedPaint, 14f, 18f)
                    }
                    val steps = dbHelper.getStepsForTask(task.taskId)
                    for (step in steps) {
                        val mark = if (step.isChecked) "[x]" else "[ ]"
                        drawWrappedText("$mark Step ${step.stepOrder}: ${step.instructionText}", bodyPaint, 14f, 24f)
                    }
                    y += 6f
                }
            }

            ensureSpace(24f)
            canvas.drawText("4. Completed Service and Repair Log", MARGIN, y, sectionPaint)
            y += 18f

            if (history.isEmpty()) {
                drawWrappedText("No completed service entries recorded yet.", mutedPaint, 15f, 6f)
            } else {
                for (entry in history) {
                    val costText = if (entry.costIncurred > 0.0) {
                        String.format(Locale.US, " (Cost: $%.2f)", entry.costIncurred)
                    } else {
                        ""
                    }
                    drawWrappedText(
                        "- ${entry.completedDate} - ${entry.taskTitle}$costText",
                        bodyPaint,
                        16f,
                        6f
                    )
                    if (entry.serviceNotes.isNotEmpty()) {
                        drawWrappedText("Log: ${entry.serviceNotes}", mutedPaint, 14f, 18f)
                    }
                    y += 4f
                }
            }

            pdfDocument.finishPage(page)

            val dossierDir = File(context.filesDir, "dossiers").apply { mkdirs() }
            val safeName = data.itemName.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(24)
            val pdfFile = File(dossierDir, "Dossier_${safeName}_${data.receiptId}.pdf")

            FileOutputStream(pdfFile).use { out ->
                pdfDocument.writeTo(out)
            }
            pdfDocument.close()

            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                pdfFile
            )

            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "Warranty and Service Dossier: ${data.itemName}")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(
                Intent.createChooser(shareIntent, "Share Service Dossier PDF").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )

            Result.success(pdfFile)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}