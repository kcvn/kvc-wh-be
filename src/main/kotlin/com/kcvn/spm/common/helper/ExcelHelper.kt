package com.kcvn.spm.common.helper

import com.kcvn.spm.common.constants.Color
import com.kcvn.spm.common.constants.ExcelConstant
import com.kcvn.spm.common.util.CommonUtils
import org.apache.poi.ss.usermodel.*
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import java.io.FileInputStream
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.*

class ExcelHelper {
    companion object {
        fun createRow(sheet: Sheet, rowIndex: Int, rowHeight: Short = 500): Row {
            val dataRow = sheet.getRow(rowIndex) ?: sheet.createRow(rowIndex)
            dataRow.height = rowHeight
            return dataRow
        }
        fun getCellValue(row: Row, colIdx: Int, format: String? = null): String {
            try {
                val cell = row.getCell(colIdx) ?: return ""
                if (!format.isNullOrEmpty() && cell.cellType == CellType.NUMERIC && DateUtil.isCellDateFormatted(cell)) {
                    val dateFormat = SimpleDateFormat(format)
                    val date = cell.dateCellValue
                    return dateFormat.format(date)
                }
                val value = when (cell.cellType) {
                    CellType.STRING -> cell.stringCellValue
                    CellType.NUMERIC -> cell.numericCellValue.toString()
                    CellType.BOOLEAN -> if (cell.booleanCellValue) "1" else "0"
                    else -> ""
                }
                return value.trim()
            } catch (e: Exception) {
                e.printStackTrace()
                return ""
            }
        }

        fun getCellValueAmoeba(row: Row, colIdx: Int, format: String? = null): String {
            try {
                val cell = row.getCell(colIdx) ?: return ""
                if (!format.isNullOrEmpty() && cell.cellType == CellType.NUMERIC && DateUtil.isCellDateFormatted(cell)) {
                    val dateFormat = SimpleDateFormat(format)
                    val date = cell.dateCellValue
                    return dateFormat.format(date)
                }
                val value = when (cell.cellType) {
                    CellType.STRING -> cell.stringCellValue
                    CellType.NUMERIC -> BigDecimal(cell.numericCellValue).toPlainString()
                    CellType.BOOLEAN -> if (cell.booleanCellValue) "1" else "0"
                    else -> ""
                }
                return value.trim()
            } catch (e: Exception) {
                e.printStackTrace()
                return ""
            }
        }

        fun getCellValueDate(row: Row, colIdx: Int): LocalDate? {
            return try {
                val cell = row.getCell(colIdx)
                when {
                    cell == null -> null

                    // Nếu ô là kiểu ngày (DATE), lấy giá trị ngày
                    cell.cellType == CellType.NUMERIC && DateUtil.isCellDateFormatted(cell) ->
                        cell.localDateTimeCellValue.toLocalDate()

                    // Nếu ô chứa số serial, chuyển đổi nó thành LocalDate
                    cell.cellType == CellType.NUMERIC ->
                        LocalDate.of(1900, 1, 1).plusDays(cell.numericCellValue.toLong() - 2)

                    // Nếu ô chứa chuỗi ngày, chuyển thành LocalDate
                    cell.cellType == CellType.STRING -> {
                        val text = cell.stringCellValue.trim()
                        try {
                            LocalDate.parse(text)
                        } catch (e: Exception) {
                            null
                        }
                    }

                    else -> null
                }
            } catch (e: Exception) {
                e.printStackTrace()
                null
            }
        }

        fun getCellValueDateAmoeba(row: Row, colIdx: Int): LocalDate? {
            return try {
                val cell = row.getCell(colIdx)
                when {
                    cell == null -> null

                    // Nếu ô là kiểu ngày (DATE), lấy giá trị ngày
                    cell.cellType == CellType.NUMERIC && DateUtil.isCellDateFormatted(cell) ->
                        cell.localDateTimeCellValue.toLocalDate()

                    // Nếu ô chứa số serial, chuyển đổi nó thành LocalDate
                    cell.cellType == CellType.NUMERIC ->
                        LocalDate.of(1900, 1, 1).plusDays(cell.numericCellValue.toLong() - 2)

                    // Nếu ô chứa chuỗi ngày, chuyển thành LocalDate với định dạng "yyyy/MM/dd"
                    cell.cellType == CellType.STRING -> {
                        val text = cell.stringCellValue.trim()
                        try {
                            val formatter = DateTimeFormatter.ofPattern("yyyy/MM/dd")
                            LocalDate.parse(text, formatter)
                        } catch (e: Exception) {
                            null
                        }
                    }

                    else -> null
                }
            } catch (e: Exception) {
                e.printStackTrace()
                null
            }
        }


        fun getCellValueCustomImportTape(row: Row, columnIndex: Int): String {
            val cell = row.getCell(columnIndex)
            val value = when (cell.cellType) {
                CellType.STRING -> cell.stringCellValue
                CellType.NUMERIC -> {
                    if (DateUtil.isCellDateFormatted(cell)) {
                        val date = cell.dateCellValue
                        val newDateFormat = SimpleDateFormat("yyyy/MM/dd")
                        newDateFormat.format(date)
                    } else {
                        DecimalFormat("#").format(cell.numericCellValue)
                    }
                }
                CellType.BOOLEAN -> cell.booleanCellValue.toString()
                CellType.FORMULA -> cell.cellFormula
                else -> ""
            }
            return value.trim()
        }


        fun setCellValue(row: Row, colIndex: Int, styleTemplate: CellStyle, value: String?) {
            row.createCell(colIndex).setCellValue(value)
            row.getCell(colIndex).cellStyle = styleTemplate
        }

        fun setCellValueInt(row: Row, colIndex: Int, styleTemplate: CellStyle, value: Int?, format: Short) {
            if (value == null) {
                row.createCell(colIndex).setCellValue("")
            } else {
                row.createCell(colIndex).setCellValue(value.toDouble())
            }
            row.getCell(colIndex).cellStyle = styleTemplate
            row.getCell(colIndex).cellStyle.dataFormat = format
        }

        fun setCellValueDouble(row: Row, colIndex: Int, styleTemplate: CellStyle, value: Double?, format: Short) {
            if (value == null) {
                row.createCell(colIndex).setCellValue("")
            } else {
                row.createCell(colIndex).setCellValue(value.toDouble())
            }
            row.getCell(colIndex).cellStyle = styleTemplate
            row.getCell(colIndex).cellStyle.dataFormat = format
        }

        fun setCellValuePercent(row: Row, colIndex: Int, styleTemplate: CellStyle, value: BigDecimal?, format: Short) {
            if (value == null) {
                row.createCell(colIndex).setCellValue("")
            } else {
                val cellValue = value.divide(BigDecimal(100), 4, RoundingMode.HALF_UP).toDouble()
                row.createCell(colIndex).setCellValue(cellValue)
            }
            row.getCell(colIndex).cellStyle = styleTemplate
            row.getCell(colIndex).cellStyle.dataFormat = format
        }

        fun createErrorCellStyle(workbook: Workbook, styleTemplate: CellStyle): CellStyle {
            val errorCellStyle = workbook.createCellStyle()
            errorCellStyle.cloneStyleFrom(styleTemplate)

            val errorFont = workbook.createFont()
            errorFont.fontName = ExcelConstant.FONT_TIMES_NEW_ROMAN
            errorFont.fontHeightInPoints = 12
            errorFont.bold = false
            errorFont.color = IndexedColors.RED.index

            errorCellStyle.setFont(errorFont)

            return errorCellStyle
        }
        fun setCellValue(row: Row, colIndex: Int, styleTemplate: CellStyle, value: Date?) {
            row.createCell(colIndex).setCellValue(value)
            row.getCell(colIndex).cellStyle = styleTemplate
        }

        fun setCellValueWithCalendar(workbook: Workbook, row: Row, colIndex: Int, style: CellStyle, value: String?, isHoliday: Boolean = false, color: String? = null, isReportDetails: Boolean = false,isNumberFormat: Boolean = false,isBold: Boolean = false,isNotBold: Boolean = false,isWrapText:Boolean = true) {
            row.createCell(colIndex).setCellValue(value)
            val cellStyle = workbook.createCellStyle()
            cellStyle.cloneStyleFrom(style)
            cellStyle.alignment = HorizontalAlignment.CENTER
            cellStyle.borderTop = style.borderTop
            cellStyle.borderLeft = BorderStyle.THIN
            cellStyle.borderRight = BorderStyle.THIN
            cellStyle.borderBottom = style.borderBottom

            if(isReportDetails){
                cellStyle.borderTop = BorderStyle.THIN
                cellStyle.borderBottom = BorderStyle.THIN
            }
            if(isWrapText){
                cellStyle.wrapText = true
            }
            if (isHoliday) {
                cellStyle.fillForegroundColor = IndexedColors.GREY_25_PERCENT.index
                cellStyle.fillPattern = FillPatternType.SOLID_FOREGROUND
            }
            if (isBold){
                val fontTemplate = workbook.getFontAt(style.fontIndex)
                val font = workbook.createFont()
                font.fontName = fontTemplate.fontName
                font.fontHeightInPoints = fontTemplate.fontHeightInPoints
                font.bold = true
                cellStyle.setFont(font)
            }
            if(isNotBold){
                val fontTemplate = workbook.getFontAt(style.fontIndex)
                val font = workbook.createFont()
                font.fontName = fontTemplate.fontName
                font.fontHeightInPoints = fontTemplate.fontHeightInPoints
                font.bold = false
                cellStyle.setFont(font)
            }
            if(!color.isNullOrEmpty()){
                if(color == Color.YELLOW){
                    cellStyle.fillForegroundColor = IndexedColors.LIGHT_YELLOW.index
                }
                else if(color == Color.ORANGE){
                    cellStyle.fillForegroundColor = IndexedColors.LIGHT_ORANGE.index
                }
                else if(color == Color.PINK){
                    cellStyle.fillForegroundColor = IndexedColors.LEMON_CHIFFON.index
                }
                cellStyle.fillPattern = FillPatternType.SOLID_FOREGROUND
            }
            if(isNumberFormat){
                if (value != null) {
                    if(value.isNotEmpty()) {
                        val dataFormat = workbook.createDataFormat()
                        style.dataFormat = dataFormat.getFormat("#,##0")
                        val numberValue = value.toDouble()
                        row.createCell(colIndex).setCellValue(numberValue)
                    }
                }
            }
            row.getCell(colIndex).cellStyle = cellStyle
        }

        fun setCellValueCustom(
            workbook: Workbook,
            row: Row,
            colIndex: Int,
            styleTemplate: CellStyle,
            value: String?,
            isBorderLeft: Boolean = true,
            isBorderRight: Boolean = true,
            isBorderTop: Boolean = true,
            isBorderBottom: Boolean = true,
            isBold: Boolean = false,
            isAlignCenter: Boolean = false,
            indexColor: Short? = null,
            isNumberFormat: Boolean = false,
            isAlignLeft: Boolean = false,
            isNotBold: Boolean = false,
            isAlignRight: Boolean = false,

            isWrapText: Boolean = true
        ) {
            val style = workbook.createCellStyle()
            style.cloneStyleFrom(styleTemplate)
            row.createCell(colIndex).setCellValue(value)
            if(isWrapText) style.wrapText = true
            if (isBorderLeft) style.borderLeft = BorderStyle.THIN else style.borderLeft = BorderStyle.NONE
            if (isBorderRight) style.borderRight = BorderStyle.THIN else style.borderRight = BorderStyle.NONE
            if (isBorderTop) style.borderTop = BorderStyle.THIN else style.borderTop = BorderStyle.NONE
            if (isBorderBottom) style.borderBottom = BorderStyle.THIN else style.borderBottom = BorderStyle.NONE
            if (isAlignCenter) style.alignment = HorizontalAlignment.CENTER
            if (isAlignLeft) style.alignment = HorizontalAlignment.LEFT
            if (isAlignRight) style.alignment = HorizontalAlignment.RIGHT
            if (indexColor != null) {
                style.fillForegroundColor = indexColor
                style.fillPattern = FillPatternType.SOLID_FOREGROUND
            }
            if (isBold) {
                val fontTemplate = workbook.getFontAt(styleTemplate.fontIndex)
                val font = workbook.createFont()
                font.fontName = fontTemplate.fontName
                font.fontHeightInPoints = fontTemplate.fontHeightInPoints
                font.bold = true
                style.setFont(font)
            }
            if (isNotBold){
                val fontTemplate = workbook.getFontAt(styleTemplate.fontIndex)
                val font = workbook.createFont()
                font.fontName = fontTemplate.fontName
                font.fontHeightInPoints = fontTemplate.fontHeightInPoints
                font.bold = false
                style.setFont(font)
            }
            if(isNumberFormat){
                if (value != null) {
                    if(value.isNotEmpty()){
                        val dataFormat = workbook.createDataFormat()
                        style.dataFormat = dataFormat.getFormat("#,##0")
                        val numberValue = value.toDouble()
                        row.createCell(colIndex).setCellValue(numberValue)
                    }
                }

            }
            row.getCell(colIndex).cellStyle = style
        }

        fun columnIsMatchingTemplate(templateUrl: String, headerRowImport: Row, indexHeaderRow: Int, rangeCheckCol: Int?): Boolean {
            val workbookTemplate = FileInputStream(templateUrl).use { x -> XSSFWorkbook(x) }
            val headerRowTemplate = workbookTemplate.getSheetAt(0).getRow(indexHeaderRow)

            val rangeCol = rangeCheckCol ?: (headerRowImport.physicalNumberOfCells + 0)

            for (i in 0 until rangeCol) {
                val templateCellValue = getCellValue(headerRowTemplate, i).lowercase()
                val importCellValue = getCellValue(headerRowImport, i).lowercase()

                if (templateCellValue != importCellValue) {
                    return false
                }
            }
            workbookTemplate.close()
            return true
        }

        fun fileIsEmpty(sheet: Sheet, rowIndex: Int): Boolean {
            val countRowCheck = if (sheet.lastRowNum < 5) sheet.lastRowNum else 5
            var isEmpty = true
            for (iRow in rowIndex until countRowCheck + 1) {
                val row = sheet.getRow(iRow)
                for (iCol in 0 until row.physicalNumberOfCells) {
                    if (getCellValue(row, iCol).isNotEmpty()) {
                        isEmpty = false
                        break
                    }
                }
                if (!isEmpty) break
            }

            return isEmpty
        }

        fun setCellHeaderStyle(workbook: Workbook): CellStyle {
            val style: CellStyle = workbook.createCellStyle()
            style.alignment = HorizontalAlignment.CENTER
            style.verticalAlignment = VerticalAlignment.CENTER
            style.borderTop = BorderStyle.THIN
            style.borderLeft = BorderStyle.THIN
            style.borderRight = BorderStyle.THIN
            style.borderBottom = BorderStyle.THIN
            style.fillPattern = FillPatternType.NO_FILL
            val font: Font = workbook.createFont()
            font.fontName = ExcelConstant.FONT_TIMES_NEW_ROMAN
            font.bold = true
            font.fontHeightInPoints = 12.toShort()
            style.setFont(font)
            return style
        }
        fun checkCalendarColumn(headerRowImport: Row, startCol: Int, endCol: Int, formats: Array<String>): Boolean {
            for (i in startCol until endCol + 1) {
                val cell = headerRowImport.getCell(i)
                if (cell.cellType == CellType.NUMERIC && DateUtil.isCellDateFormatted(cell)) {
                    continue
                }
                val cellValue = getCellValue(headerRowImport, i)
                if (cellValue.isEmpty()) return false
                var isDate = false
                for (format in formats) {
                    val formatter = DateTimeFormatter.ofPattern(format)
                    try {
                        formatter.parse(cellValue)
                        isDate = true
                        break
                    } catch (e: DateTimeParseException) {
                        continue
                    }
                }
                if (!isDate) return false
            }
            return true
        }

        fun getCellStyleResultCol(workbook: Workbook, styleTemplate: CellStyle, hasFontColor: Boolean = true): CellStyle {
            val cellStyle = workbook.createCellStyle()
            cellStyle.cloneStyleFrom(styleTemplate)
            val fontTemplate = workbook.getFontAt(styleTemplate.fontIndex)
            val font = workbook.createFont()
            font.fontName = fontTemplate.fontName
            font.fontHeightInPoints = fontTemplate.fontHeightInPoints
            if (hasFontColor) {
                font.color = IndexedColors.RED.index
                cellStyle.setFont(font)
            }
            cellStyle.verticalAlignment = VerticalAlignment.CENTER
            cellStyle.alignment = HorizontalAlignment.LEFT
            cellStyle.wrapText = true
            return cellStyle
        }

        fun getCellStyleCommon(workbook: Workbook): CellStyle {
            val style: CellStyle = workbook.createCellStyle()
            style.borderBottom = BorderStyle.THIN
            style.borderTop = BorderStyle.THIN
            style.borderRight = BorderStyle.THIN
            style.borderLeft = BorderStyle.THIN
            style.wrapText = true
            style.verticalAlignment = VerticalAlignment.CENTER

            val font: Font = workbook.createFont()
            font.fontName = ExcelConstant.FONT_TIMES_NEW_ROMAN
            font.fontHeightInPoints = 12.toShort()
            style.setFont(font)

            return style
        }

        fun createColResult(headerRow: Row, sheet: Sheet): Int {
            val colEmpty = headerRow.firstOrNull { x -> getCellValue(headerRow, x.columnIndex) == "" }
            val colResult = headerRow.firstOrNull { x -> getCellValue(headerRow, x.columnIndex) == CommonUtils.getMessage("excel.colResultName") }
            val colIndexResult = colResult?.columnIndex ?: (colEmpty?.columnIndex ?: (headerRow.lastCellNum + 0))

            if (colResult == null) {
                headerRow.createCell(colIndexResult).setCellValue(CommonUtils.getMessage("excel.colResultName"))
            } else {
                headerRow.getCell(colIndexResult).setCellValue(CommonUtils.getMessage("excel.colResultName"))
            }
            val headerStyle = headerRow.getCell(0).cellStyle
            headerRow.getCell(colIndexResult).cellStyle.cloneStyleFrom(headerStyle)
            sheet.setColumnWidth(colIndexResult, 15000)

            return colIndexResult
        }
    }
}