package com.kcvn.spm.app.transaction.sending.service

import com.kcvn.spm.common.enums.EProductionGroup
import com.kcvn.spm.app.backlogwh.service.BacklogWhService
import com.kcvn.spm.app.transaction.sending.payload.request.*
import com.kcvn.spm.app.transaction.sending.payload.response.NewTempSendingResponse
import com.kcvn.spm.app.transaction.sending.payload.response.SendingRequestDetailResponse
import com.kcvn.spm.app.transaction.sending.payload.response.SendingRequestListResponse
import com.kcvn.spm.app.transaction.sending.payload.response.SendingResponse
import com.kcvn.spm.app.transaction.sending.payload.response.TempSendingResultInquiryResponse
import com.kcvn.spm.app.transaction.sending.payload.response.ValidateSendTransResponse
import com.kcvn.spm.common.constants.Constants
import com.kcvn.spm.common.constants.ExcelConstant
import com.kcvn.spm.common.constants.PdfConstant
import com.kcvn.spm.common.exception.BusinessException
import com.kcvn.spm.common.exception.BusinessExceptionDetail
import com.kcvn.spm.common.helper.ExcelHelper
import com.kcvn.spm.common.helper.PdfHelper
import com.kcvn.spm.common.payload.BasePagingResponse
import com.kcvn.spm.common.payload.BaseResponse
import com.kcvn.spm.common.payload.DropdownResponse
import com.kcvn.spm.common.payload.model.FileContentModel
import com.kcvn.spm.common.util.CommonUtils
import com.kcvn.spm.model.tables.pojos.BacklogWh
import com.kcvn.spm.model.tables.pojos.CancelSendingTransactions
import com.kcvn.spm.model.tables.pojos.NewBacklogWh
import com.kcvn.spm.model.tables.pojos.NewTempSendingTransactions
import com.kcvn.spm.model.tables.pojos.NewTempSendingTransactionsChecking
import com.kcvn.spm.model.tables.pojos.SendingFormList
import com.kcvn.spm.model.tables.pojos.SendingPickingList
import com.kcvn.spm.model.tables.pojos.SendingRequestList
import com.kcvn.spm.model.tables.pojos.SendingRequestListDetail
import com.kcvn.spm.model.tables.pojos.SendingTransactions
import com.kcvn.spm.model.tables.pojos.TempSendingCheckingTransactions
import com.kcvn.spm.model.tables.pojos.TempSendingTransactions
import com.kcvn.spm.repository.*
import org.apache.poi.ss.usermodel.HorizontalAlignment
import org.apache.poi.ss.usermodel.Row
import org.apache.poi.ss.usermodel.WorkbookFactory
import org.apache.poi.xssf.usermodel.XSSFWorkbook
import org.springframework.data.domain.Pageable
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.multipart.MultipartFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

@Service
@Transactional
class SendingTransactionsService(
    private val sendingRepo: SendingTransactionsRepository,
    private val tempSendingRepo: TempSendingTransactionsRepository,
    private val cancelTempSendingRepo: CancelSendingTransactionsRepository,
    private val tempSendingImportedRepo: TempSendingImportedRepository,
    private val tempSendingCheckingRepo: TempSendingCheckingTransactionsRepository,
    private val backlogWhService: BacklogWhService,
    private val backlogWhRepository: BacklogWhRepository,
    private val sendingRequestFormListRepository: SendingRequestFormListRepository,
    private val sendingRequestListRepository: SendingRequestListRepository,
    private val sendingRequestListDetailRepository: SendingRequestListDetailRepository,
    private val pdfHelper: PdfHelper,
    private val sendingPickingListRepository: SendingPickingListRepository,
    private val newTempSendingTransactionRepository: NewTempSendingTransactionRepository,
    private val newTempSendingCheckingTransactionRepository: NewTempSendingCheckingTransactionRepository,
    private val splittingRepository: SplittingRepository,
) {
    fun saveSendingRequest(requestList: List<SendingRequest>){
        requestList.firstOrNull { it.requestQty <= BigDecimal.ZERO }?.let {
            throw BusinessExceptionDetail(
                "Số lượng yêu cầu phải lớn hơn 0", "${it.receivingDate} - ${it.poNumber} - ${it.lotNo}"
            )
        }

        val requestListGrouped = requestList.groupBy { it.receivingDate to it.poNumber }

        requestListGrouped.keys
            .sortedWith(compareBy({ it.first }, { it.second }))
            .forEach { (receivingDate, poNumber) -> backlogWhRepository.lockBacklogByRecDatePo(receivingDate, poNumber) }

        requestListGrouped.forEach { (key, requests) ->
            val (receivingDate, poNumber) = key
            val existedRequest = sendingRequestListRepository.findByReceivingDatePO(poNumber, receivingDate)
            val itemCode = requests[0].itemCode
            val itemType = requests[0].itemType
            val itemName = requests[0].itemName
            val productionGroup = requests[0].productionGroup
            // Snapshot tai thoi diem tao yeu cau (da lock backlog theo receivingDate-PO o tren):
            // backlogQty = ton cua PO, availableQty = ton - cac yeu cau dang xu ly khac (chua tru yeu cau nay)
            val backlogQty = backlogWhRepository.sumBacklogQtyByRecDatePo(receivingDate, poNumber)
            val availableQty = backlogQty - sendingRequestListRepository.sumProcessingQtyByReceivingDatePO(receivingDate, poNumber)
            val sendingRequestRec = SendingRequestList(
                receivingDate = receivingDate,
                poNumber = poNumber,
                itemCode = itemCode,
                itemType = itemType,
                itemName = itemName,
                productionGroup = productionGroup,
                requestQty = requests.sumOf { it.requestQty },
                seqNo = (existedRequest?.seqNo ?: 0) + 1,
                status = 1,
                backlogQty = backlogQty,
                availableQty = availableQty,
            )
            val requestListId = sendingRequestListRepository.save(sendingRequestRec)

            requests.forEach { request ->
                // Một lot có thể nằm ở nhiều package nên cộng tất cả dòng backlog
                val backlogQty = backlogWhRepository.findBacklogByRecDatePoAndLotNo(request.receivingDate, request.poNumber, request.lotNo)
                    .orEmpty().sumOf { it.backlogQty ?: BigDecimal.ZERO }
                val processingQty = sendingRequestListDetailRepository
                    .findProcessingRequestByReceivingDatePOAndLot(request.receivingDate, request.poNumber, request.lotNo)
                    .orEmpty().sumOf { it.requestQty ?: BigDecimal.ZERO }
                if (processingQty + request.requestQty > backlogQty)
                    throw BusinessExceptionDetail(
                        "Không đủ tồn kho", "${request.receivingDate} - ${request.poNumber} - ${request.lotNo}"
                    )

                val sendingRequestDetailRec = SendingRequestListDetail(
                    receivingDate = request.receivingDate,
                    poNumber = request.poNumber,
                    lotNo = request.lotNo,
                    requestQty = request.requestQty,
                    sendingRequestId = requestListId
                )
                sendingRequestListDetailRepository.save(sendingRequestDetailRec)
            }
        }
    }

    fun getSendingRequestList(request: SendingRequestListSearchRequest, pageable: Pageable): BasePagingResponse<SendingRequestListResponse>{
        val data = sendingRequestListRepository.getList(request, pageable)
        return BasePagingResponse(
            data.first,
            data.second
        )
    }

    fun exportSendingRequestListPdf(requestList: List<ExportPDFSendingRequestListRequest>, pageable: Pageable): BaseResponse<FileContentModel> {
        if (requestList.isEmpty()) throw BusinessException("Chưa chọn yêu cầu để xuất")

        val vnZone = ZoneId.of("Asia/Ho_Chi_Minh")
        // created_date lưu theo UTC, đổi sang giờ VN trước khi in
        val items = sendingRequestListRepository.getListByKeys(requestList, pageable)
            .map { it.copy(createdDate = it.createdDate?.atZoneSameInstant(vnZone)?.toOffsetDateTime()) }

        // Mỗi trang tối đa ROWS_PER_PAGE dòng, trang cuối bù null để luôn vẽ đủ dòng trống
        val rowsPerPage = PdfConstant.PURCHASING_OUTGOING_ROWS_PER_PAGE
        val pages = items.chunked(rowsPerPage)
            .ifEmpty { listOf(emptyList()) }
            .map { page -> page + List(rowsPerPage - page.size) { null } }

        val now = LocalDateTime.now(vnZone)
        val pdfBytes = pdfHelper.render(
            PdfConstant.TEMPLATE_PURCHASING_OUTGOING,
            mapOf(
                "items" to items,
                "pages" to pages,
                "rowsPerPage" to rowsPerPage,
                "printedDate" to now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")),
                "printedBy" to (CommonUtils.loggedInUser() ?: Constants.SYSTEM),
            )
        )

        val response = FileContentModel(
            fileName = "PurchasingOutgoing_${now.format(DateTimeFormatter.ofPattern("yyyy_MM_dd_HH_mm_ss"))}.pdf",
            contentType = PdfConstant.PDF_CONTENT_TYPE,
            content = pdfBytes
        )
        return BaseResponse(response)
    }

    fun getSendingRequestDetail(request: SendingRequestDetailSearchRequest, pageable: Pageable): BasePagingResponse<SendingRequestDetailResponse>{
        val sendingRequest = sendingRequestListRepository.findByReceivingDatePOAndSeqNo(request.poNumber, request.receivingDate, request.seqNo)
            ?: throw BusinessExceptionDetail(
                "Không tìm thấy yêu cầu", "${request.poNumber} - ${request.receivingDate} - ${request.seqNo}"
            )
        val detailData = sendingRequestListDetailRepository.getListDetailByRequestId(sendingRequest.id!!, pageable)
        val responseData = detailData.map {
            SendingRequestDetailResponse(
                poNumber = sendingRequest.poNumber,
                itemCode = sendingRequest.itemCode,
                itemName = sendingRequest.itemName,
                productionGroup = sendingRequest.productionGroup,
                receivingDate = sendingRequest.receivingDate,
                seqNo = sendingRequest.seqNo,
                lotNo = it.lotNo,
                requestQty = it.requestQty,
                status = sendingRequest.status,
                comment = sendingRequest.comment
            )

        }
        return BasePagingResponse(
            responseData,
            sendingRequestListDetailRepository.countDetailByRequestId(sendingRequest.id!!)
        )
    }

    fun declineSendingRequestList(request: List<SendingRequestForDeny>){
        request.forEach { request ->
            val rec = sendingRequestListRepository.findByReceivingDatePOAndSeqNo(request.poNumber, request.receivingDate, request.seqNo)
                ?: throw BusinessExceptionDetail(
            "Không tìm thấy yêu cầu", "${request.poNumber} - ${request.receivingDate} - ${request.seqNo}"
        )
            // Chỉ decline được request đang chờ (1) hoặc đã gom phiếu (2); decline là trạng thái cuối
            if (rec.status != 1 && rec.status != 2) throw BusinessExceptionDetail(
                if (rec.status == 3) "Yêu cầu đã bị từ chối" else "Yêu cầu đã hoàn tất, không thể từ chối",
                "${request.poNumber} - ${request.receivingDate} - ${request.seqNo}"
            )
            rec.status = 3
            rec.comment = request.comment
            sendingRequestListRepository.update(rec)
        }
    }

    fun confirmSendingRequestList(request: SendingRequestForConfirm){
        //save Sending Form
        val formCode = request.formCode
        val existForm = sendingRequestFormListRepository.findByFormCode(formCode)
        if (existForm != null) throw BusinessExceptionDetail(
            "Mã phiếu đã tồn tại, hãy điền mã phiếu khác", formCode
        )
        val sendingForm = SendingFormList(
            formCode = formCode,
            isApproved = false
        )
        val sendingFormId = sendingRequestFormListRepository.save(sendingForm)

        // Khoá backlog theo receivingDate-PO (thứ tự cố định) để 2 lần confirm đồng thời không phân bổ trùng hàng
        request.requests
            .map { it.receivingDate to it.poNumber }
            .distinct()
            .sortedWith(compareBy({ it.first }, { it.second }))
            .forEach { (receivingDate, poNumber) -> backlogWhRepository.lockBacklogByRecDatePo(receivingDate, poNumber) }

        request.requests.forEach { request ->
           //update Sending Request List Status and add Sending Form ID

            val rec = sendingRequestListRepository.findByReceivingDatePOAndSeqNo(request.poNumber, request.receivingDate, request.seqNo)
                ?: throw BusinessExceptionDetail(
                    "Không tìm thấy yêu cầu", "${request.poNumber} - ${request.receivingDate} - ${request.seqNo}"
                )
            when (rec.status) {
                1 -> {}
                3 -> throw BusinessExceptionDetail("Yêu cầu đã bị từ chối, không thể xác nhận", "${request.poNumber} - ${request.receivingDate} - ${request.seqNo}")
                else -> throw BusinessExceptionDetail("Yêu cầu đã được xác nhận, không thể xác nhận tiếp", "${request.poNumber} - ${request.receivingDate} - ${request.seqNo}")
            }

            rec.status = 2
            rec.sendingFormId = sendingFormId
            sendingRequestListRepository.update(rec)

            //create Picking List
            val requestLotList = sendingRequestListDetailRepository.getListDetailByRequestId(rec.id!!)
            requestLotList.forEach{ detail ->
                val backlog = backlogWhRepository
                    .findBacklogByRecDatePoAndLotNo(detail.receivingDate!!, detail.poNumber!!, detail.lotNo!!)
                    .orEmpty().sortedBy { it.createdDate }
                val processingPickingList = sendingPickingListRepository
                    .findAllByPORecDateAndLot(detail.poNumber!!, detail.receivingDate!!, detail.lotNo!!)
                    .orEmpty()

                // availableBacklog = backlog - existedPickingList, ghép theo PO + receiving date + lot no + package
                // (1 package chứa nhiều PO/lot nên không được trừ theo mỗi package)
                val processingQtyByKey = processingPickingList
                    .groupBy { listOf(it.poNumber, it.receivingDate, it.lotNo, it.packageCode) }
                    .mapValues { (_, list) -> list.sumOf { it.requestQty ?: BigDecimal.ZERO } }
                val availableBacklog = backlog
                    .map {
                        val key = listOf(it.poNumber, it.receivingDate, it.lotNo, it.packageCode)
                        it to it.backlogQty!! - (processingQtyByKey[key] ?: BigDecimal.ZERO)
                    }
                    .filter { (_, availableQty) -> availableQty > BigDecimal.ZERO }

                if (availableBacklog.sumOf { it.second } < detail.requestQty!!) throw BusinessExceptionDetail(
                    "Không đủ tồn kho", "${detail.receivingDate} - ${detail.poNumber} - ${detail.lotNo}"
                )

                // Lấy lần lượt từng package còn khả dụng cho tới khi đủ requestQty
                var remainQty = detail.requestQty!!
                val newPickingList = mutableListOf<SendingPickingList>()
                for ((current, availableQty) in availableBacklog) {
                    if (remainQty <= BigDecimal.ZERO) break
                    val pickQty = minOf(availableQty, remainQty)
                    newPickingList += SendingPickingList(
                        sendingRequestDetailId = detail.id,
                        receivingDate = detail.receivingDate,
                        poNumber = detail.poNumber,
                        packageCode = current.packageCode,
                        requestQty = pickQty,
                        itemCode = current.itemCode,
                        itemType = current.itemType,
                        itemName = current.itemName,
                        productionGroup = current.productionGroup,
                        lotNo = detail.lotNo,
                        issueDate = current.issueDate,
                        storageLocation = current.storageLocation,
                        unit = current.unit,
                        isDeleted = false
                    )
                    remainQty -= pickQty
                }
                sendingPickingListRepository.saveAll(newPickingList)
            }
        }
    }

    fun getListFormCodeDropdown(formStatus: String, isIncludeGe3Days: Boolean): BaseResponse<List<DropdownResponse>> {
        val listFormCode = sendingRequestFormListRepository.getListFormCode(formStatus, isIncludeGe3Days)

        // Map DropDownResponse
        val dropDownList: List<DropdownResponse> = listFormCode.map { formCode ->
            DropdownResponse(
                formCode,
                formCode
            )
        }

        return BaseResponse(data = dropDownList)
    }

    // Dropdown location group của 1 phiếu (form code): ký tự đầu của BIN các dòng picking, không trùng
    fun getLocationGroupDropDown(formCode: String): BaseResponse<List<DropdownResponse>> {
        val dropDownList = sendingPickingListRepository.findBinListByFormCode(formCode.trim())
            .mapNotNull { it.trim().firstOrNull()?.toString() }
            .distinct()
            .sorted()
            .map { DropdownResponse(it, it) }

        return BaseResponse(data = dropDownList)
    }

    fun getTempSendingResult(request: NewTempSendingSearchRequest, pageable: Pageable? = null): BasePagingResponse<NewTempSendingResponse> {
        val data = newTempSendingTransactionRepository.getResult(request, pageable)


        return BasePagingResponse(data = data.first, data.second)
    }

    fun exportTempSendingResult(request: NewTempSendingSearchRequest, pageable: Pageable? = null): BaseResponse<FileContentModel> {
        val data = newTempSendingTransactionRepository.getResult(request, pageable)


        val fileTemplate = File("${System.getProperty("user.dir")}/target/classes/assets/template/ExportTempSendingTemplate.xlsx")
        val workbook = FileInputStream(fileTemplate).use { x -> XSSFWorkbook(x) }
        val sheet = workbook.getSheetAt(0)

        val rowNumber = 0
        val style = ExcelHelper.getCellStyleCommon(workbook)
        style.alignment = HorizontalAlignment.CENTER

        val numberStyle = workbook.createCellStyle()
        numberStyle.cloneStyleFrom(style)
        numberStyle.alignment = HorizontalAlignment.RIGHT

        val numberFormat = workbook.createDataFormat().getFormat("#,##0")

        val tempSendingResultList = data.first

        var rowNumberFill = 1
        for (item in tempSendingResultList) {
            val status = if (item.result == "SAME") "KHỚP" else "LỆCH"
            val row: Row = sheet.createRow(rowNumberFill++)

            val formattedReceivingDate = item.receivingDate?.format(DateTimeFormatter.ofPattern("dd/MM/yyyy")) ?: ""
            ExcelHelper.setCellValue(row, 0, style, formattedReceivingDate)
            ExcelHelper.setCellValue(row, 1, style, item.locationCode)
            ExcelHelper.setCellValue(row, 2, style, item.poNumber)
            ExcelHelper.setCellValue(row, 3, style, item.itemName)
            ExcelHelper.setCellValue(row, 4, style, item.packageCode)
            ExcelHelper.setCellValue(row, 5, style, item.lotNo)
            ExcelHelper.setCellValueDouble(row, 6, numberStyle, item.requestQty?.toDouble(), numberFormat)
            ExcelHelper.setCellValueDouble(row, 7, numberStyle, item.scannedQty?.toDouble(), numberFormat)
            ExcelHelper.setCellValueDouble(row, 8, numberStyle, item.checkedQty?.toDouble(), numberFormat)
            ExcelHelper.setCellValue(row, 9, style, status)
        }

        sheet.forceFormulaRecalculation = true

        sheet.createFreezePane(5, 1)

        val byteArrayOutputStream = ByteArrayOutputStream()
        workbook.write(byteArrayOutputStream)
        val excelBytes = byteArrayOutputStream.toByteArray()

        val response = FileContentModel(
            fileName = CommonUtils.getMessage("temp_sending_result_${request.formCode}.xlsx", arrayOf(
                LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy_MM_dd_HH_mm_ss"))
            )),
            contentType = ExcelConstant.EXCEL_CONTENT_TYPE,
            content = excelBytes
        )

        workbook.close()

        return BaseResponse(response)
    }

    fun saveTempSendingTransaction(request: List<TempSendingTransactionRequest>){
        if (request.isEmpty()) throw BusinessException("Chưa có dữ liệu scan")
        val errors = mutableListOf<String>()

        //kiem tra co trung clientScanId trong request khong
        request.mapNotNull { it.clientScanId }.groupingBy { it }.eachCount()
            .filterValues { it > 1 }.keys
            .forEach { errors += "clientScanId $it bị gửi trùng trong lần này" }
        if (errors.isNotEmpty()) throw BusinessExceptionDetail("", errors.joinToString("; "))

        // clientScanId đã được lưu trước đó thì báo lỗi và dừng, không lưu dòng nào
        request.filter { newTempSendingTransactionRepository.findByClientScanId(it.clientScanId!!) != null }
            .forEach { errors += " ${it.packageCode} - ${it.lotNo} đã được lưu trước đó" }
        if (errors.isNotEmpty()) throw BusinessExceptionDetail("", errors.joinToString("; "))

        // 1 form code có thể có nhiều dòng picking cùng package + lot (nhiều request),
        // nên khoá các dòng picking của form rồi phân bổ số lượng scan lần lượt cho từng dòng
        // theo số lượng còn thiếu = request_qty - đã scan (đã lưu trước đó + đã phân bổ trong lần này)
        val allocationsByScan = linkedMapOf<TempSendingTransactionRequest, MutableList<Pair<SendingPickingList, BigDecimal>>>()
        request.groupBy { it.formCode!! }.toSortedMap().forEach { (formCode, scans) ->
            val pickings = sendingPickingListRepository.lockActiveByFormCodeAndPackages(formCode, scans.map { it.packageCode!! }.distinct())
            val scannedQtyById = newTempSendingTransactionRepository.sumScannedQtyByPickingIds(pickings.map { it.id!! }).toMutableMap()
            val pickingsByPackageLot = pickings
                .sortedWith(compareBy({ it.createdDate }, { it.id }))
                .groupBy { it.packageCode!! to it.lotNo!! }

            scans.forEach { scan ->
                val candidates = pickingsByPackageLot[scan.packageCode!! to scan.lotNo!!]
                if (candidates.isNullOrEmpty()) {
                    errors += "$formCode - ${scan.packageCode} - ${scan.lotNo}: yêu cầu không tồn tại hoặc không còn hiệu lực"
                    return@forEach
                }
                var remainingQty = scan.scannedQty!!
                for (picking in candidates) {
                    if (remainingQty <= BigDecimal.ZERO) break
                    val scannedQty = scannedQtyById[picking.id] ?: BigDecimal.ZERO
                    val availableQty = picking.requestQty!! - scannedQty
                    if (availableQty <= BigDecimal.ZERO) continue
                    val allocatedQty = remainingQty.min(availableQty)
                    allocationsByScan.getOrPut(scan) { mutableListOf() } += picking to allocatedQty
                    scannedQtyById[picking.id!!] = scannedQty + allocatedQty
                    remainingQty -= allocatedQty
                }
                if (remainingQty > BigDecimal.ZERO)
                    errors += "$formCode - ${scan.packageCode} - ${scan.lotNo}: số lượng scan vượt số lượng cần lấy (${candidates.sumOf { it.requestQty!! }}), dư $remainingQty"
            }
        }
        if (errors.isNotEmpty()) throw BusinessExceptionDetail("Không thể lưu kết quả scan", errors.distinct().joinToString("; "))

        val today = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"))
        request.map { it.packageCode!! to it.lotNo!! }
            .distinct()
            .sortedWith(compareBy({ it.first }, { it.second }))
            .forEach { (packageCode, lotNo) -> newTempSendingTransactionRepository.lockSeqNo(packageCode, lotNo, today) }

        // 1 lần scan bị tách ra nhiều dòng picking thì các dòng dùng chung clientScanId và seqNo,
        // chỉ dòng đầu giữ notMinusBoxQty của request, các dòng sau = true để không trừ box 2 lần
        allocationsByScan.forEach { (scan, allocations) ->
            val latestSeqNo =
                newTempSendingTransactionRepository.findMaxSeqNo(scan.packageCode!!, scan.lotNo!!, today)
                    ?: 0
            allocations.forEachIndexed { index, (picking, allocatedQty) ->
                newTempSendingTransactionRepository.save(
                    NewTempSendingTransactions(
                        clientScanId = scan.clientScanId,
                        sendingPickingListId = picking.id,
                        packageCode = picking.packageCode,
                        lotNo = picking.lotNo,
                        seqNo = latestSeqNo + 1,
                        notMinusBoxQty = if (index == 0) scan.notMinusBoxQty else true,
                        scannedQty = allocatedQty
                    )
                )
            }
        }
    }

    fun saveTempSendingCheckingTransaction(request: List<TempSendingCheckingTransactionRequest>){
        if (request.isEmpty()) throw BusinessException("Chưa có dữ liệu scan")
        val errors = mutableListOf<String>()

        //kiem tra co trung clientScanId trong request khong
        request.mapNotNull { it.clientScanId }.groupingBy { it }.eachCount()
            .filterValues { it > 1 }.keys
            .forEach { errors += "clientScanId $it bị gửi trùng trong lần này" }
        if (errors.isNotEmpty()) throw BusinessExceptionDetail("", errors.joinToString("; "))

        // clientScanId đã được lưu trước đó thì báo lỗi và dừng, không lưu dòng nào
        request.filter { newTempSendingCheckingTransactionRepository.findByClientScanId(it.clientScanId!!) != null }
            .forEach { errors += " ${it.poNumber} - ${it.lotNo} đã được lưu trước đó" }
        if (errors.isNotEmpty()) throw BusinessExceptionDetail("", errors.joinToString("; "))

        // Giống saveTempSendingTransaction: khoá các dòng picking của form theo PO + lot rồi phân bổ số lượng check
        // lần lượt cho từng dòng theo số lượng còn thiếu = request_qty - đã check (đã lưu + đã phân bổ trong lần này)
        val allocationsByScan = linkedMapOf<TempSendingCheckingTransactionRequest, MutableList<Pair<SendingPickingList, BigDecimal>>>()
        request.groupBy { it.formCode!! }.toSortedMap().forEach { (formCode, scans) ->
            val pickings = sendingPickingListRepository.lockActiveByFormCodeAndPoNumbers(formCode, scans.map { it.poNumber!! }.distinct())
            val checkedQtyById = newTempSendingCheckingTransactionRepository.sumScannedQtyByPickingIds(pickings.map { it.id!! }).toMutableMap()
            val pickingsByPoLot = pickings
                .sortedWith(compareBy({ it.createdDate }, { it.id }))
                .groupBy { it.poNumber!! to it.lotNo!! }

            scans.forEach { scan ->
                val candidates = pickingsByPoLot[scan.poNumber!! to scan.lotNo!!]
                if (candidates.isNullOrEmpty()) {
                    errors += "$formCode - ${scan.poNumber} - ${scan.lotNo}: yêu cầu không tồn tại hoặc không còn hiệu lực"
                    return@forEach
                }
                var remainingQty = scan.checkedQty!!
                for (picking in candidates) {
                    if (remainingQty <= BigDecimal.ZERO) break
                    val checkedQty = checkedQtyById[picking.id] ?: BigDecimal.ZERO
                    val availableQty = picking.requestQty!! - checkedQty
                    if (availableQty <= BigDecimal.ZERO) continue
                    val allocatedQty = remainingQty.min(availableQty)
                    allocationsByScan.getOrPut(scan) { mutableListOf() } += picking to allocatedQty
                    checkedQtyById[picking.id!!] = checkedQty + allocatedQty
                    remainingQty -= allocatedQty
                }
                // nếu vượt qua số lượng vẫn cho lưu: phần dư cộng vào dòng picking cuối
                if (remainingQty > BigDecimal.ZERO) {
                    val allocations = allocationsByScan.getOrPut(scan) { mutableListOf() }
                    val lastPicking = candidates.last()
                    if (allocations.lastOrNull()?.first == lastPicking)
                        allocations[allocations.lastIndex] = lastPicking to allocations.last().second + remainingQty
                    else
                        allocations += lastPicking to remainingQty
                    checkedQtyById[lastPicking.id!!] = (checkedQtyById[lastPicking.id] ?: BigDecimal.ZERO) + remainingQty
                }
            }
        }
        if (errors.isNotEmpty()) throw BusinessExceptionDetail("Không thể lưu kết quả scan", errors.distinct().joinToString("; "))

        val today = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"))
        allocationsByScan.keys.map { it.lotNo!! }
            .distinct()
            .sorted()
            .forEach { lotNo -> newTempSendingCheckingTransactionRepository.lockSeqNo(lotNo, today) }

        // 1 lần check bị tách ra nhiều dòng picking thì các dòng dùng chung clientScanId và seqNo,
        // chỉ dòng đầu giữ notMinusBoxQty của request, các dòng sau = true để không trừ box 2 lần
        allocationsByScan.forEach { (scan, allocations) ->
            val latestSeqNo =
                newTempSendingCheckingTransactionRepository.findMaxSeqNo(scan.lotNo!!, today)
                    ?: BigDecimal.ZERO
            allocations.forEachIndexed { index, (picking, allocatedQty) ->
                newTempSendingCheckingTransactionRepository.save(
                    NewTempSendingTransactionsChecking(
                        clientScanId = scan.clientScanId,
                        sendingPickingListId = picking.id,
                        checkedQty = allocatedQty,
                        lotNo = picking.lotNo,
                        seqNo = latestSeqNo + BigDecimal.ONE,
                        notMinusBoxQty = if (index == 0) scan.notMinusBoxQty else true,
                    )
                )
            }
        }
    }

    // file txt (tab-separated, khong header): 1, itemCode, lotNo, lotNo, updatedDate, prodGroup, sourceSloc, destSloc, quantity, unit
    @Transactional(readOnly = true)
    fun exportNotSyncedSapTxt(): ByteArray {
        val dateFormatter = DateTimeFormatter.ofPattern("yyyyMMdd")
        val content = newTempSendingTransactionRepository.getNotSyncedSapForExport().joinToString(separator = "\r\n") {
            listOf(
                "1",
                it.itemCode.orEmpty(),
                it.lotNo.orEmpty(),
                it.lotNo.orEmpty(),
                it.updatedDate?.atZoneSameInstant(ZoneId.systemDefault())?.format(dateFormatter).orEmpty(),
                EProductionGroup.sapCodeOfName(it.productionGroup),
                it.storageLocation.orEmpty(),
                toDestStorageLocation(it.storageLocation),
                (it.quantity ?: BigDecimal.ZERO).stripTrailingZeros().toPlainString(),
                it.unit.orEmpty(),
            ).joinToString("\t")
        }
        return content.toByteArray(Charsets.UTF_8)
    }

    // kho WH (L...) xuat sang kho tuong ung (M...)
    private fun toDestStorageLocation(sourceStorageLocation: String?): String = when (sourceStorageLocation) {
        "L000" -> "M000"
        "L001" -> "M001"
        else -> ""
    }

    fun approveSendingForm(formCode: String){
        val sendingForm = sendingRequestFormListRepository.findByFormCode(formCode)
        if (sendingForm == null || sendingForm.isApproved == true) throw BusinessExceptionDetail(
            "Form $formCode đã được duyệt hoặc không tồn tại", "formCode = $formCode"
        )
        val tempSendingList = newTempSendingTransactionRepository.getTempSendingListByFormCode(formCode = formCode)
        tempSendingList?.forEach {
            val pickingList = sendingPickingListRepository.findById(it.sendingPickingListId!!)
            //save sending trans
            val locationCode = splittingRepository.findByPackage(it.packageCode!!) ?: throw BusinessExceptionDetail(
                "Không tìm thấy BIN của package ${it.packageCode}",""
            )
            newTempSendingTransactionRepository.updateSourceLocationCode(it.id!!, locationCode.locationCode!!)
            val sendingTrans = SendingTransactions(
                sourceLocationCode = locationCode.locationCode,
                destLocationCode = "KVC",
                sourcePackageCode = it.packageCode,
                destPackageCode = it.packageCode,
                poNumber = pickingList!!.poNumber,
                qty = it.scannedQty,
                seqNo = it.seqNo,
                transactionType = "OUT_ONLY",
                receivingDate = pickingList.receivingDate,
                lotNo = it.lotNo,
                formCode = formCode,
                newTempSendingTransactionId = it.id,
            )
            val sendingId = sendingRepo.saveSendingTrans(sendingTrans)
            val backlog = NewBacklogWh(
                packageCode = it.packageCode,
                lotNo = it.lotNo,
                backlogQty = it.scannedQty,
                boxQty = if(it.notMinusBoxQty!!) 0 else 1
            )
            backlogWhService.minusBacklog(locationCode.locationCode!!, backlog, "OUT_ONLY", sendingId, !it.notMinusBoxQty!!)
        }
        sendingForm.isApproved = true
        sendingRequestFormListRepository.update(sendingForm)

        val requestList = sendingRequestListRepository.findByFormId(sendingForm.id!!)
        // Request đã decline (3) giữ nguyên trạng thái, không chuyển sang hoàn tất
        requestList.filter { it.status != 3 }.forEach {
            it.status = 4
            sendingRequestListRepository.update(it)
        }
//        tempSendingImportedRepo.updateAfterApprove(formCode)
//        sendingRepo.copyToSendingTable(formCode)
    }

    ////////////

    fun getList(request: SendingSearchRequest, pageable: Pageable): BasePagingResponse<SendingResponse> {
        val moving = sendingRepo.getList(request, pageable)
        val data = moving.first.map {
            SendingResponse(
                sourceLocationCode = it.sourceLocationCode,
                destLocationCode = it.destLocationCode,
                poNumber = it.poNumber,
                qty = it.qty,
                seq = it.seqNo,
                createdDate = it.createdDate
            )
        }
        return BasePagingResponse(
            data,
            moving.second
        )
    }

    fun getTempSendingList(formCode: String, poNumber: String?, pageable: Pageable):BasePagingResponse<TempSendingResultInquiryResponse>{
        val data = tempSendingRepo.getListForApprove(formCode, poNumber, pageable)
        return BasePagingResponse(
            data.first,
            data.second
        )
    }

    fun getScannedTempSendingList(formCode: String?): List<TempSendingTransactions>? {
        val data = tempSendingRepo.getListByFormCode(formCode)

        return data
    }

    fun getScannedTempSendingCheckingList(formCode: String): List<TempSendingCheckingTransactions>? {
        val data = tempSendingCheckingRepo.getListByFormCode(formCode)

        return data
    }


    fun approveSendingFormOld(formCode: String){
        val sendingList = tempSendingRepo.getListByFormCode(formCode)
        if (sendingList.isEmpty()) throw BusinessExceptionDetail(
            CommonUtils.getMessage("form.code.approved"), "formCode = $formCode"
        )
        sendingList.forEach {
            val backlog = backlogWhRepository.findExistBacklogByPackageCode(it.sourcePackageCode!!)
            if (backlog == null || backlog.backlogQty!! < it.qty) throw BusinessExceptionDetail(
                CommonUtils.getMessage("not.enough.backlog ${it.sourcePackageCode} - ${it.sourceLocationCode}"), "locationCode = ${it.sourceLocationCode}, packageCode = ${it.sourcePackageCode}"
            )
            val boxQty: Int = if (it.notMinusBoxQty == true) {
                0
            } else {
                1
            }
            val backlogData = BacklogWh(
                null,
                backlog.locationCode,
                it.poNumber,
                it.sourcePackageCode,
                it.qty,
                boxQty,
                backlog.receivingDate,
                it.inspectionDate,
                isEntried = true
            )
            backlogWhService.oldMinusBacklog(backlogData, "OUT_ONLY", it.id)
        }
        tempSendingImportedRepo.updateAfterApprove(formCode)
        sendingRepo.copyToSendingTable(formCode)
    }

    fun exportExcel(pageable: Pageable): BaseResponse<FileContentModel> {
        val listBacklogResponse = sendingRepo.getExcelList(pageable)
        val fileTemplate = File("${System.getProperty("user.dir")}/target/classes/assets/template/ExportSendingTemplate.xlsx")
        val workbook = FileInputStream(fileTemplate).use { x -> XSSFWorkbook(x) }
        val sheet = workbook.getSheetAt(0)

        val rowNumber = 0
        val dataRow: Row = sheet.getRow(rowNumber) ?: sheet.createRow(rowNumber)
        val style = ExcelHelper.getCellStyleCommon(workbook)
        style.alignment = HorizontalAlignment.CENTER

        val numberStyle = workbook.createCellStyle()
        numberStyle.cloneStyleFrom(style)
        numberStyle.alignment = HorizontalAlignment.RIGHT

        val numberFormat = workbook.createDataFormat().getFormat("#,##0")

        val listBacklog = listBacklogResponse.first

        var rowNumberFill = 1
        for (item in listBacklog) {
            val row: Row = sheet.createRow(rowNumberFill++)

            val formattedDate = item.receivingDate?.format(DateTimeFormatter.ofPattern("yyyy/MM/dd")) ?: ""
            val formattedRequestDate = item.requestDate?.format(DateTimeFormatter.ofPattern("yyyy/MM/dd")) ?: ""
            ExcelHelper.setCellValue(row, 0, style, formattedDate)
            ExcelHelper.setCellValue(row, 1, style, item.poNumber)
            ExcelHelper.setCellValueInt(row, 2, numberStyle, item.qty?.toInt() ?: 0, numberFormat)
            ExcelHelper.setCellValue(row, 3, style, formattedRequestDate)
            ExcelHelper.setCellValue(row, 4, style, item.formCode)
        }

//        for (i in 1 until rowNumberFill) {
//            val row = sheet.getRow(i) ?: sheet.createRow(i)
//            val formulaCell = row.createCell(2, CellType.FORMULA)
//            formulaCell.cellFormula = "TEXT(D${i + 1},\"#,##0.0\")"
//            formulaCell.cellStyle = numberStyle
//        }
        sheet.forceFormulaRecalculation = true

        sheet.createFreezePane(4, 1)

        val byteArrayOutputStream = ByteArrayOutputStream()
        workbook.write(byteArrayOutputStream)
        val excelBytes = byteArrayOutputStream.toByteArray()

        val response = FileContentModel(
            fileName = CommonUtils.getMessage("ExportSending.xlsx", arrayOf(
                LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy_MM_dd_HH_mm_ss"))
            )),
            contentType = ExcelConstant.EXCEL_CONTENT_TYPE,
            content = excelBytes
        )

        workbook.close()

        return BaseResponse(response)
    }

    fun importExcel(file: MultipartFile): BaseResponse<List<ImportSending>> {
        val templateUrl = "${System.getProperty("user.dir")}/target/classes/assets/template/ImportSendingTemplate.xlsx"
        val workbook = WorkbookFactory.create(file.inputStream)
        try {
            val sheet = workbook.getSheetAt(0)
            val rowIndex = 1
            val headerRow = sheet.getRow(0)
            if (!ExcelHelper.columnIsMatchingTemplate(templateUrl, headerRow, 0, 4))
                throw BusinessException(CommonUtils.getMessage("validate.excel.invalidFormat"))
            if (!sheet.any { x -> x.rowNum >= rowIndex } || ExcelHelper.fileIsEmpty(sheet, rowIndex))
                throw BusinessException(CommonUtils.getMessage("import.file.empty"))
            val updatedList = mutableListOf<ImportSending>()

            for (row in sheet.filter { x -> x.rowNum >= rowIndex }) {
                val status = ExcelHelper.getCellValue(row, 3)
                if (status != "Success") continue

                val importSendingData = ImportSending(
                    receivingDate = ExcelHelper.getCellValueDateAmoeba(row, 0),
                    poNumber = ExcelHelper.getCellValueAmoeba(row, 1),
                    qty = ExcelHelper.getCellValueAmoeba(row, 2).toBigDecimalOrNull() ?: BigDecimal.ZERO,
                    formCode = ExcelHelper.getCellValueAmoeba(row, 4)
                )

                val isSuccess = sendingRepo.updateIsUpdatedAmoeba(importSendingData)
                if (isSuccess) {
                    updatedList.add(importSendingData)
                }
            }
            return BaseResponse(updatedList, CommonUtils.getMessage("Updated"))
        } catch (e: Exception) {
            throw e
        } finally {
            workbook.close()
        }
    }

    fun validateSourceBacklogFromSending(request: List<SendingTransactionRequest>): List<ValidateSendTransResponse> {
        val list = aggregateSendingRequests(request)
        val response = mutableListOf<ValidateSendTransResponse>()
        list.forEach {
            val backlog = backlogWhService.getByLocationAndPackageAndPO(it.sourceLocationCode!!, it.sourcePackageCode!!, it.poNumber!!)
            if (it.qty!! > backlog.backlogQty!!) {
                val vmr = ValidateSendTransResponse(
                    sourceLocationCode = it.sourceLocationCode,
                    sourcePackageCode = it.sourcePackageCode,
                    poNumber = it.poNumber
                )
                response.add(vmr)
            }
        }
        return response
    }

    fun aggregateSendingRequests(sendingTransactionRequests: List<SendingTransactionRequest>): List<ValidateSendTransRequest> {
        return sendingTransactionRequests
            .groupBy { Triple(it.locationCode, it.packageCode, it.poNumber) }
            .map { (key, group) ->
                ValidateSendTransRequest(
                    sourceLocationCode = key.first,
                    sourcePackageCode = key.second,
                    poNumber = key.third,
                    qty = group.sumOf { it.qty ?: BigDecimal.ZERO }
                )
            }
    }

    fun saveSendTrans(request: List<SendingTransactionRequest>) {
//        val removeList = request
//            .map { Triple(it.formCode, it.poNumber, it.inspectionDate) }
//            .distinct()
//        removeList.forEach { (formCode, poNumber, inspectionDate) ->
//            tempSendingRepo.deleteSendingTrans(formCode, poNumber, inspectionDate)
//        }
        val list = createSendTransRequestWithSeq(request)

        list.forEach {
            // get receivingDate
            val backlog = backlogWhRepository.findByLocationAndPackageAndPO(it.sourceLocationCode!!, it.packageCode!!, it.poNumber!!)
            if (backlog == null || backlog.backlogQty!! < it.qty) throw BusinessExceptionDetail(
                    CommonUtils.getMessage("not.enough.backlog"), "locationCode = ${it.sourceLocationCode}, packageCode = ${it.packageCode}"
                )
            val receivingDate = backlog.receivingDate
            val tempSendTran = TempSendingTransactions(
                null,
                it.formCode,
                it.sourceLocationCode,
                "KVC",
                it.packageCode,
                it.packageCode,
                it.poNumber,
                it.qty,
                it.seqNo,
                "OUT_ONLY",
                receivingDate,
                it.inspectionDate,
                notMinusBoxQty = it.notMinusBoxQty,
                minBinCode = it.minBinCode,
                lotNo = backlog.lotNo,
                issueDate = backlog.issueDate
            )
            tempSendingRepo.saveTempSendingTrans(tempSendTran)
        }
    }

    fun cancelSendTrans(request: List<SendingTransactionRequest>) {
//        val removeList = request
//            .map { Triple(it.formCode, it.poNumber, it.inspectionDate) }
//            .distinct()
//        removeList.forEach { (formCode, poNumber, inspectionDate) ->
//            tempSendingRepo.deleteSendingTrans(formCode, poNumber, inspectionDate)
//        }


        request.forEach {
            val tempSendingTrans = tempSendingRepo.getOneTransaction(it)
                ?: throw BusinessExceptionDetail(
                    "Xuất hàng không tồn tại", "formCode = ${it.formCode}, packageCode = ${it.packageCode}, qty = ${it.qty}"
                )
            val cancelTempSendingTrans = CancelSendingTransactions (
                sourceLocationCode = it.locationCode,
                destLocationCode = "KVC",
                sourcePackageCode = it.packageCode,
                destPackageCode = it.packageCode,
                poNumber = it.poNumber,
                qty = it.qty,
                seqNo = tempSendingTrans.seqNo
            )
            cancelTempSendingRepo.save(cancelTempSendingTrans)
            tempSendingRepo.deleteTempSendingTrans(tempSendingTrans.formCode, tempSendingTrans.sourcePackageCode, tempSendingTrans.seqNo)
//            val backlog = backlogWhRepository.findByLocationAndPackageAndPO(
//                it.locationCode.toString(),
//                it.packageCode.toString(),
//                it.poNumber.toString()
//            )?: throw BusinessExceptionDetail(
//                "Tồn kho không tồn tại", "formCode = ${it.formCode}, packageCode = ${it.packageCode}, qty = ${it.qty}"
//            )
//            backlog.backlogQty = backlog.backlogQty!!.plus(it.qty!!)
//            backlog.boxQty = if (tempSendingList.first().notMinusBoxQty == true) backlog.boxQty else backlog.boxQty?.plus(1)
//            backlogWhRepository.save(backlog)
        }
    }

    fun saveSendCheckingTrans(request: List<SendingTransactionRequest>) {
        val removeList = request
            .map { Pair(it.formCode, it.poNumber) }
            .distinct()
        removeList.forEach { (formCode, poNumber) ->
            tempSendingCheckingRepo.deleteSendingTrans(formCode, poNumber)
        }

        request.forEach {
            // get receivingDate
            //val backlog = backlogWhRepository.findByLocationAndPackageAndPO(it.sourceLocationCode!!, it.packageCode!!, it.poNumber!!)
            //val receivingDate = backlog?.receivingDate
            val tempSendTran = TempSendingCheckingTransactions(
                null,
                formCode = it.formCode,
                sourceLocationCode = it.locationCode,
                poNumber = it.poNumber,
                qty = it.qty,
                inspectionDate = it.inspectionDate
            )
            tempSendingCheckingRepo.saveTempSendingCheckingTrans(tempSendTran)
        }
    }

    fun createSendTransRequestWithSeq(requests: List<SendingTransactionRequest>): List<SendTransRequestWithSeq> {
        val todayUtc = OffsetDateTime.now(ZoneOffset.UTC).toLocalDate()
        return requests
            .groupBy { Triple(it.locationCode, it.packageCode, it.poNumber) }
            .flatMap { (key, group) ->
                val (sourceLocationCode, sourcePackageCode, poNumber) = key
                //val latestSendingSeqNo = sendingRepo.findLatestSending(sourceLocationCode!!, sourcePackageCode!!, poNumber!!, todayUtc)?.seqNo ?: 0
                val latestTempSendingSeqNo = tempSendingRepo.findLatestTempSending(sourceLocationCode!!, sourcePackageCode!!, poNumber!!, todayUtc)?.seqNo ?: 0

                group.mapIndexed { index, sendTransRequest ->
                    SendTransRequestWithSeq(
                        formCode = sendTransRequest.formCode,
                        inspectionDate = sendTransRequest.inspectionDate,
                        sourceLocationCode = sendTransRequest.locationCode,
                        packageCode = sendTransRequest.packageCode,
                        poNumber = sendTransRequest.poNumber,
                        qty = sendTransRequest.qty,
                        notMinusBoxQty = sendTransRequest.notMinusBoxQty,
                        seqNo = latestTempSendingSeqNo + index + 1, // Bắt đầu từ latestSeqNo + 1, tăng dần
                        minBinCode = sendTransRequest.minBinCode
                    )
                }
            }
    }

    fun createSendCheckingTransRequestWithSeq(requests: List<SendingTransactionRequest>): List<SendTransRequestWithSeq> {
        val todayUtc = OffsetDateTime.now(ZoneOffset.UTC).toLocalDate()
        return requests
            .groupBy { Triple(it.locationCode, it.packageCode, it.poNumber) }
            .flatMap { (key, group) ->
                val (sourceLocationCode, sourcePackageCode, poNumber) = key
                val latestSeqNo = sendingRepo.findLatestSending(sourceLocationCode!!, sourcePackageCode!!, poNumber!!, todayUtc)?.seqNo ?: 0

                group.mapIndexed { index, sendTransRequest ->
                    SendTransRequestWithSeq(
                        formCode = sendTransRequest.formCode,
                        inspectionDate = sendTransRequest.inspectionDate,
                        sourceLocationCode = sendTransRequest.locationCode,
                        packageCode = sendTransRequest.packageCode,
                        poNumber = sendTransRequest.poNumber,
                        qty = sendTransRequest.qty,
                        notMinusBoxQty = sendTransRequest.notMinusBoxQty,
                        seqNo = latestSeqNo + index + 1 // Bắt đầu từ latestSeqNo + 1, tăng dần
                    )
                }
            }
    }

}