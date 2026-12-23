package com.examhelper.shua.ui.platform

import java.awt.HeadlessException
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.UnsupportedFlavorException
import java.awt.dnd.DnDConstants
import java.awt.dnd.DropTarget
import java.awt.dnd.DropTargetDragEvent
import java.awt.dnd.DropTargetDropEvent
import java.awt.dnd.DropTargetEvent
import java.awt.dnd.DropTargetListener
import java.awt.image.BufferedImage
import java.io.File
import java.io.IOException
import javax.imageio.ImageIO

sealed interface ClipboardPayload {
    data class ImageFile(val file: File) : ClipboardPayload
    data class Files(val files: List<File>) : ClipboardPayload
    data class Text(val text: String) : ClipboardPayload
    data object Empty : ClipboardPayload
}

/** 读取系统剪贴板中的图片、文件或文本；不支持的格式或读取失败时返回 [ClipboardPayload.Empty]。 */
fun readClipboardPayload(tempDir: File): ClipboardPayload {
    return try {
        val clipboard = Toolkit.getDefaultToolkit().systemClipboard
        when {
            clipboard.isDataFlavorAvailable(DataFlavor.imageFlavor) -> {
                val image = clipboard.getData(DataFlavor.imageFlavor)
                writeClipboardImage(image, tempDir)
                    ?.let { ClipboardPayload.ImageFile(it) }
                    ?: ClipboardPayload.Empty
            }
            clipboard.isDataFlavorAvailable(DataFlavor.javaFileListFlavor) -> {
                val raw = clipboard.getData(DataFlavor.javaFileListFlavor)
                val files = (raw as? List<*>)?.mapNotNull { it as? File }.orEmpty()
                if (files.isEmpty()) ClipboardPayload.Empty else ClipboardPayload.Files(files)
            }
            clipboard.isDataFlavorAvailable(DataFlavor.stringFlavor) -> {
                val text = clipboard.getData(DataFlavor.stringFlavor) as? String
                if (text == null) ClipboardPayload.Empty else ClipboardPayload.Text(text)
            }
            else -> ClipboardPayload.Empty
        }
    } catch (_: UnsupportedFlavorException) {
        ClipboardPayload.Empty
    } catch (_: IOException) {
        ClipboardPayload.Empty
    } catch (_: IllegalStateException) {
        ClipboardPayload.Empty
    } catch (_: HeadlessException) {
        ClipboardPayload.Empty
    }
}

private fun writeClipboardImage(image: Any, tempDir: File): File? {
    val buffered = when (image) {
        is BufferedImage -> image
        is java.awt.Image -> {
            val width = image.getWidth(null)
            val height = image.getHeight(null)
            if (width <= 0 || height <= 0) {
                null
            } else {
                BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB).also { canvas ->
                    val graphics = canvas.createGraphics()
                    try {
                        graphics.drawImage(image, 0, 0, null)
                    } finally {
                        graphics.dispose()
                    }
                }
            }
        }
        else -> null
    } ?: return null
    if (!tempDir.exists()) tempDir.mkdirs()
    if (!tempDir.isDirectory) return null
    val file = File.createTempFile("clipboard-", ".png", tempDir)
    return if (ImageIO.write(buffered, "png", file)) {
        file
    } else {
        file.delete()
        null
    }
}

/** 在 AWT 窗口上安装文件拖放目标，返回可安全重复调用的卸载回调。 */
fun installWindowFileDropTarget(
    window: java.awt.Window,
    onFilesDropped: (List<File>) -> Unit
): () -> Unit {
    val listener = object : DropTargetListener {
        private fun accepts(event: DropTargetDragEvent): Boolean =
            event.transferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor)

        override fun dragEnter(dtde: DropTargetDragEvent) {
            if (accepts(dtde)) dtde.acceptDrag(DnDConstants.ACTION_COPY) else dtde.rejectDrag()
        }

        override fun dragOver(dtde: DropTargetDragEvent) {
            if (accepts(dtde)) dtde.acceptDrag(DnDConstants.ACTION_COPY) else dtde.rejectDrag()
        }

        override fun dropActionChanged(dtde: DropTargetDragEvent) {
            if (accepts(dtde)) dtde.acceptDrag(DnDConstants.ACTION_COPY) else dtde.rejectDrag()
        }

        override fun dragExit(dte: DropTargetEvent) = Unit

        override fun drop(dtde: DropTargetDropEvent) {
            val transferable = dtde.transferable
            if (!transferable.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
                dtde.rejectDrop()
                return
            }
            dtde.acceptDrop(DnDConstants.ACTION_COPY)
            var completed = false
            try {
                val raw = transferable.getTransferData(DataFlavor.javaFileListFlavor)
                val files = (raw as? List<*>)?.mapNotNull { it as? File }.orEmpty()
                if (files.isNotEmpty()) {
                    runCatching { onFilesDropped(files) }
                    completed = true
                }
            } catch (_: UnsupportedFlavorException) {
                completed = false
            } catch (_: IOException) {
                completed = false
            } catch (_: IllegalStateException) {
                completed = false
            } finally {
                runCatching { dtde.dropComplete(completed) }
            }
        }
    }

    val dropTarget = DropTarget().apply {
        defaultActions = DnDConstants.ACTION_COPY
        addDropTargetListener(listener)
        component = window
        isActive = true
    }

    return {
        runCatching {
            if (dropTarget.isActive) dropTarget.isActive = false
            if (window.dropTarget === dropTarget) window.dropTarget = null
        }
        Unit
    }
}
