package com.example.studentarchives.service.Fmy;

import com.example.studentarchives.common.ResultCode;
import com.example.studentarchives.config.Lzw.LlmProperties;
import com.example.studentarchives.dto.Fmy.common.response.OcrResultResponse;
import com.example.studentarchives.entity.file.AttachmentRelation;
import com.example.studentarchives.entity.foundation.Dictionary;
import com.example.studentarchives.exception.BusinessException;
import com.example.studentarchives.repository.AttachmentRelationRepository;
import com.example.studentarchives.repository.DictionaryRepository;
import com.example.studentarchives.service.Lzw.LlmClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Service;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 证书/佐证材料 OCR 识别服务
 * <p>
 * 面向「成果墙上传证书」与「申报上传佐证资料」两个场景：前端先经 {@code POST /common/upload}
 * 上传文件拿到 {@code fileId}，再调用 {@code POST /common/files/{fileId}/ocr} 获取识别结果，
 * 由前端弹窗确认后回填表单。识别结果**不落库**，最终仍由成果墙/申报接口做业务校验。
 * <p>
 * 识别引擎复用项目已有的大模型基础设施（OpenAI 兼容视觉模型 + 文本模型）：
 * <ul>
 *   <li>图片：OSS 签名 URL 直接交给视觉模型识别；</li>
 *   <li>PDF：优先用 PDFBox 抽取文本层交给文本模型；扫描件（无文本层）渲染首页为图片再走视觉模型。</li>
 * </ul>
 * AI 未配置或调用失败时返回 {@code recognized=false} 与提示信息，不阻塞上传/填表流程。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OcrService {

    /** 识别来源：图片视觉识别 */
    private static final String SOURCE_IMAGE = "image";
    /** 识别来源：PDF 文本层抽取 */
    private static final String SOURCE_PDF_TEXT = "pdf_text";
    /** 识别来源：扫描件 PDF 渲染首页后视觉识别 */
    private static final String SOURCE_PDF_RENDER = "pdf_render";

    /** 交给大模型拉取图片的签名 URL 有效期（分钟） */
    private static final int IMAGE_URL_EXPIRE_MINUTES = 15;
    /** 返回的证书原文最大长度 */
    private static final int MAX_RAW_TEXT_LENGTH = 4000;
    /** 单个字段值的最大长度（防止模型输出异常长文本） */
    private static final int MAX_FIELD_LENGTH = 120;
    /** PDF 文本层少于此长度视为扫描件，改走渲染识别 */
    private static final int PDF_TEXT_MIN_LENGTH = 30;
    /** 注入提示词的 PDF 文本最大长度 */
    private static final int PDF_TEXT_MAX_LENGTH = 12000;
    /** 图片超过该大小先压缩再交给视觉模型（视觉模型对单图大小有限制） */
    private static final long IMAGE_COMPRESS_THRESHOLD = 4 * 1024 * 1024L;
    /** 压缩后图片最长边（像素） */
    private static final int IMAGE_MAX_SIDE = 2000;
    /** 扫描件 PDF 渲染分辨率 */
    private static final int PDF_RENDER_DPI = 150;
    /** OCR 抽取为确定性任务，使用低温度与较小的最大 token（智谱视觉模型 max_tokens 上限为 1024） */
    private static final double OCR_TEMPERATURE = 0.1;
    private static final int OCR_MAX_TOKENS = 1024;

    /** 字段抽取系统提示词：要求严格输出 JSON，缺失字段留空，不允许编造 */
    private static final String OCR_SYSTEM_PROMPT = """
            你是证书信息抽取助手。请识别证书、获奖证明、荣誉证书或佐证材料中的信息，仅输出一个 JSON 对象，不要输出解释、Markdown 代码块或其他文字。
            JSON 字段如下（全部为字符串，未识别到的字段填空字符串，禁止编造）：
            {
              "certificateName": "证书名称或奖项名称",
              "issuingUnit": "颁发单位或主办单位",
              "certificateNo": "证书编号",
              "obtainedTime": "获得日期，格式 yyyy-MM-dd，无法确定填空字符串",
              "awardLevel": "获奖等级原文，如 一等奖、二等奖、优秀奖、国家级，无法确定填空字符串",
              "participantRole": "本人角色，如 负责人、成员、独立完成，无法确定填空字符串",
              "winnerName": "获奖人/持证人姓名",
              "competitionName": "竞赛或活动名称",
              "workName": "作品或项目名称",
              "rawText": "证书上的主要文字内容"
            }
            """;

    private static final Pattern DATE_PATTERN =
            Pattern.compile("((?:19|20)\\d{2})\\s*[-/.年]\\s*(\\d{1,2})\\s*[-/.月]\\s*(\\d{1,2})");
    private static final Pattern DATE_COMPACT_PATTERN =
            Pattern.compile("((?:19|20)\\d{2})(\\d{2})(\\d{2})");

    private final AttachmentRelationRepository attachmentRelationRepository;
    private final DictionaryRepository dictionaryRepository;
    private final OssFileService ossFileService;
    private final LlmClient llmClient;
    private final LlmProperties llmProperties;
    private final ObjectMapper objectMapper;

    /**
     * 识别证书/佐证材料文件（仅返回建议值，不写业务数据）。
     *
     * @param fileId 文件 ID（须为当前用户上传）
     * @param userId 当前登录用户 ID
     * @return 识别结果；AI 未配置或调用失败时 {@code recognized=false} 并携带提示
     */
    public OcrResultResponse recognize(Long fileId, Long userId) {
        if (fileId == null) {
            throw new BusinessException(ResultCode.PARAM_MISSING, "文件 ID 不能为空");
        }
        AttachmentRelation relation = attachmentRelationRepository.findByIdAndUserId(fileId, userId)
                .orElseThrow(() -> new BusinessException(ResultCode.DATA_NOT_EXIST, "文件不存在"));

        String mimeType = relation.getMimeType();
        boolean image = isImage(mimeType);
        boolean pdf = isPdf(mimeType);
        if (!image && !pdf) {
            throw new BusinessException(ResultCode.FILE_FORMAT_ERROR, "仅支持图片或 PDF 文件识别");
        }
        if (isBlank(llmProperties.getApiKey())) {
            return degraded(relation, "AI 识别服务未配置，暂无法自动识别，请手动填写");
        }

        List<String> warnings = new ArrayList<>();
        String tempObjectKey = null;
        try {
            List<LlmClient.ChatMessage> messages;
            String model;
            String source;
            String fallbackRawText = null;

            if (image) {
                if (isBlank(llmProperties.getVisionModel())) {
                    return degraded(relation, "未配置视觉模型，暂无法识别图片证书，请手动填写");
                }
                ImageSource imageSource = resolveImageSource(relation);
                tempObjectKey = imageSource.tempObjectKey();
                messages = visionMessages(imageSource.url());
                model = llmProperties.getVisionModel();
                source = SOURCE_IMAGE;
            } else {
                byte[] pdfBytes = ossFileService.readObject(relation.getFilePath());
                if (pdfBytes == null || pdfBytes.length == 0) {
                    throw new BusinessException(ResultCode.FILE_NOT_FOUND, "文件不存在或已失效");
                }
                String pdfText = extractPdfText(pdfBytes);
                if (pdfText.strip().length() >= PDF_TEXT_MIN_LENGTH) {
                    messages = textMessages(pdfText);
                    model = llmProperties.getModel();
                    source = SOURCE_PDF_TEXT;
                    fallbackRawText = truncate(pdfText.strip(), MAX_RAW_TEXT_LENGTH);
                } else {
                    if (isBlank(llmProperties.getVisionModel())) {
                        return degraded(relation, "未配置视觉模型，暂无法识别扫描件 PDF，请上传图片或手动填写");
                    }
                    byte[] pageImage = renderFirstPage(pdfBytes);
                    if (pageImage == null) {
                        return degraded(relation, "PDF 解析失败，请上传更清晰的证书图片或手动填写");
                    }
                    tempObjectKey = ossFileService.uploadBytes(pageImage, "image/png", "temp", "ocr", "ocr-page-1.png");
                    messages = visionMessages(ossFileService.generatePresignedUrl(tempObjectKey, IMAGE_URL_EXPIRE_MINUTES));
                    model = llmProperties.getVisionModel();
                    source = SOURCE_PDF_RENDER;
                }
            }

            LlmClient.ChatResult result = llmClient.chat(messages, model, OCR_TEMPERATURE, OCR_MAX_TOKENS);
            OcrResultResponse.OcrFields fields = parseFields(result.content());
            boolean recognized = hasAnyValue(fields);
            if (!recognized) {
                warnings.add("未识别到有效的证书信息，请上传更清晰的图片或 PDF，或手动填写");
            }
            String rawText = extractRawText(result.content());
            if (isBlank(rawText)) {
                rawText = fallbackRawText;
            }

            log.info("证书 OCR 识别完成: fileId={}, source={}, recognized={}, model={}, cost={}ms",
                    fileId, source, recognized, result.model(), result.generationTimeMs());

            return OcrResultResponse.builder()
                    .fileId(relation.getId())
                    .fileName(relation.getOriginalName())
                    .mimeType(mimeType)
                    .recognized(recognized)
                    .source(source)
                    .modelName(result.model())
                    .generationTimeMs((int) result.generationTimeMs())
                    .fields(fields)
                    .rawText(rawText)
                    .warnings(warnings)
                    .build();
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.warn("证书 OCR 识别失败: fileId={}, mimeType={}", fileId, mimeType, e);
            return degraded(relation, "OCR 识别失败，请稍后重试或手动填写");
        } finally {
            if (tempObjectKey != null) {
                try {
                    ossFileService.deleteFile(tempObjectKey);
                } catch (Exception e) {
                    log.warn("OCR 临时文件清理失败: objectKey={}", tempObjectKey, e);
                }
            }
        }
    }

    // ==================== 提示词与模型调用 ====================

    /** 图片识别消息：证书图片以多模态 content parts 传给视觉模型 */
    private List<LlmClient.ChatMessage> visionMessages(String imageUrl) {
        List<Map<String, Object>> parts = new ArrayList<>();
        parts.add(Map.of("type", "text", "text", "请识别这张证书/佐证材料图片，并按系统要求输出 JSON。"));
        parts.add(Map.of("type", "image_url", "image_url", Map.of("url", imageUrl)));
        return List.of(
                new LlmClient.ChatMessage("system", OCR_SYSTEM_PROMPT),
                new LlmClient.ChatMessage("user", parts));
    }

    /** PDF 文本层识别消息：直接把抽取到的文字交给文本模型 */
    private List<LlmClient.ChatMessage> textMessages(String pdfText) {
        String content = "以下是从证书 PDF 中抽取的文字，请按系统要求抽取字段并输出 JSON：\n"
                + truncate(pdfText.strip(), PDF_TEXT_MAX_LENGTH);
        return List.of(
                new LlmClient.ChatMessage("system", OCR_SYSTEM_PROMPT),
                new LlmClient.ChatMessage("user", content));
    }

    // ==================== JSON 解析 ====================

    /** 解析模型输出为建议字段；无法解析时返回空字段对象（不抛异常） */
    private OcrResultResponse.OcrFields parseFields(String content) {
        OcrResultResponse.OcrFields fields = new OcrResultResponse.OcrFields();
        JsonNode root = readJsonObject(content);
        if (root == null) {
            return fields;
        }
        fields.setCertificateName(textValue(root, "certificateName"));
        fields.setIssuingUnit(textValue(root, "issuingUnit"));
        fields.setCertificateNo(textValue(root, "certificateNo"));
        fields.setObtainedTime(normalizeDate(textValue(root, "obtainedTime")));
        fields.setAwardLevel(textValue(root, "awardLevel"));
        fields.setAwardLevelCode(matchDictCode("award_level", fields.getAwardLevel()));
        fields.setParticipantRole(textValue(root, "participantRole"));
        fields.setParticipantRoleCode(matchDictCode("participant_role", fields.getParticipantRole()));
        fields.setWinnerName(textValue(root, "winnerName"));
        fields.setCompetitionName(textValue(root, "competitionName"));
        fields.setWorkName(textValue(root, "workName"));
        return fields;
    }

    /** 从模型输出中提取 JSON 对象（容忍 Markdown 代码块与前后说明文字） */
    private JsonNode readJsonObject(String content) {
        if (isBlank(content)) {
            return null;
        }
        String text = content.trim();
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(text.substring(start, end + 1));
            return node != null && node.isObject() ? node : null;
        } catch (Exception e) {
            log.warn("OCR 模型输出 JSON 解析失败: {}", truncate(text, 200));
            return null;
        }
    }

    /** 读取 JSON 字符串字段并做去空白、长度截断；空串返回 null */
    private String textValue(JsonNode root, String key) {
        JsonNode node = root.path(key);
        if (!node.isTextual()) {
            return null;
        }
        String value = node.asText().trim();
        if (value.isEmpty()) {
            return null;
        }
        return truncate(value, MAX_FIELD_LENGTH);
    }

    /** 提取证书原文（rawText 字段），截断后返回 */
    private String extractRawText(String content) {
        JsonNode root = readJsonObject(content);
        if (root == null) {
            return null;
        }
        JsonNode node = root.path("rawText");
        if (!node.isTextual() || node.asText().isBlank()) {
            return null;
        }
        return truncate(node.asText().trim(), MAX_RAW_TEXT_LENGTH);
    }

    // ==================== 文件处理 ====================

    /** 图片签名 URL；大图先压缩再上传临时对象，避免超出视觉模型单图大小限制 */
    private ImageSource resolveImageSource(AttachmentRelation relation) {
        if (!ossFileService.exists(relation.getFilePath())) {
            throw new BusinessException(ResultCode.FILE_NOT_FOUND, "文件不存在或已失效");
        }
        if (relation.getFileSize() != null && relation.getFileSize() > IMAGE_COMPRESS_THRESHOLD) {
            byte[] original = ossFileService.readObject(relation.getFilePath());
            if (original != null) {
                byte[] compressed = compressImage(original);
                if (compressed != null && compressed.length < original.length) {
                    String key = ossFileService.uploadBytes(compressed, "image/jpeg", "temp", "ocr", "ocr-image.jpg");
                    return new ImageSource(
                            ossFileService.generatePresignedUrl(key, IMAGE_URL_EXPIRE_MINUTES), key);
                }
            }
        }
        String url = ossFileService.generatePresignedUrl(relation.getFilePath(), IMAGE_URL_EXPIRE_MINUTES);
        if (url == null) {
            throw new BusinessException(ResultCode.FILE_NOT_FOUND, "文件不存在或已失效");
        }
        return new ImageSource(url, null);
    }

    /** PDFBox 抽取文本层；失败返回空串，交由渲染分支处理 */
    private String extractPdfText(byte[] pdfBytes) {
        try (PDDocument document = PDDocument.load(pdfBytes)) {
            return new PDFTextStripper().getText(document);
        } catch (Exception e) {
            log.warn("PDF 文本层抽取失败，尝试渲染首页识别", e);
            return "";
        }
    }

    /** 渲染 PDF 首页为 PNG 字节，供视觉模型识别扫描件 */
    private byte[] renderFirstPage(byte[] pdfBytes) {
        try (PDDocument document = PDDocument.load(pdfBytes)) {
            if (document.getNumberOfPages() == 0) {
                return null;
            }
            BufferedImage image = new PDFRenderer(document).renderImageWithDPI(0, PDF_RENDER_DPI);
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            ImageIO.write(image, "png", output);
            return output.toByteArray();
        } catch (Exception e) {
            log.warn("PDF 首页渲染失败", e);
            return null;
        }
    }

    /** 压缩图片为 JPEG（最长边 {@link #IMAGE_MAX_SIDE}，质量 0.85）；无法解码时返回 null */
    private byte[] compressImage(byte[] imageBytes) {
        try {
            BufferedImage source = ImageIO.read(new ByteArrayInputStream(imageBytes));
            if (source == null) {
                return null;
            }
            int width = source.getWidth();
            int height = source.getHeight();
            double scale = Math.min(1.0, IMAGE_MAX_SIDE / (double) Math.max(width, height));
            int targetWidth = Math.max(1, (int) Math.round(width * scale));
            int targetHeight = Math.max(1, (int) Math.round(height * scale));

            BufferedImage target = new BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_INT_RGB);
            Graphics2D graphics = target.createGraphics();
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            graphics.drawImage(source, 0, 0, targetWidth, targetHeight, null);
            graphics.dispose();

            ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(0.85f);
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            try (ImageOutputStream imageOutput = ImageIO.createImageOutputStream(output)) {
                writer.setOutput(imageOutput);
                writer.write(null, new IIOImage(target, null, null), param);
            } finally {
                writer.dispose();
            }
            return output.toByteArray();
        } catch (Exception e) {
            log.warn("图片压缩失败，使用原图识别", e);
            return null;
        }
    }

    // ==================== 字段归一化 ====================

    /** 将模型返回的各种日期格式归一为 yyyy-MM-dd；无法解析返回 null */
    private String normalizeDate(String raw) {
        if (isBlank(raw)) {
            return null;
        }
        Matcher matcher = DATE_PATTERN.matcher(raw);
        if (matcher.find()) {
            return buildDate(matcher.group(1), matcher.group(2), matcher.group(3));
        }
        matcher = DATE_COMPACT_PATTERN.matcher(raw);
        if (matcher.find()) {
            return buildDate(matcher.group(1), matcher.group(2), matcher.group(3));
        }
        return null;
    }

    private String buildDate(String year, String month, String day) {
        try {
            return LocalDate.of(Integer.parseInt(year), Integer.parseInt(month), Integer.parseInt(day))
                    .format(DateTimeFormatter.ISO_LOCAL_DATE);
        } catch (Exception e) {
            return null;
        }
    }

    /** 识别文本命中的字典项编码：按字典名长度倒序匹配，避免短词误命中 */
    private String matchDictCode(String dictType, String text) {
        if (isBlank(text)) {
            return null;
        }
        return dictionaryRepository.findActiveByDictType(dictType).stream()
                .filter(d -> d.getDictName() != null && !d.getDictName().isBlank())
                .filter(d -> text.contains(d.getDictName()))
                .max(Comparator.comparingInt(d -> d.getDictName().length()))
                .map(Dictionary::getDictCode)
                .orElse(null);
    }

    // ==================== 辅助 ====================

    /** AI 不可用/识别失败的降级响应：不抛异常，避免阻塞上传与填表 */
    private OcrResultResponse degraded(AttachmentRelation relation, String warning) {
        List<String> warnings = new ArrayList<>();
        warnings.add(warning);
        return OcrResultResponse.builder()
                .fileId(relation.getId())
                .fileName(relation.getOriginalName())
                .mimeType(relation.getMimeType())
                .recognized(false)
                .fields(new OcrResultResponse.OcrFields())
                .warnings(warnings)
                .build();
    }

    private static boolean hasAnyValue(OcrResultResponse.OcrFields fields) {
        return fields != null && (isNotBlank(fields.getCertificateName())
                || isNotBlank(fields.getIssuingUnit())
                || isNotBlank(fields.getCertificateNo())
                || isNotBlank(fields.getObtainedTime())
                || isNotBlank(fields.getAwardLevel())
                || isNotBlank(fields.getParticipantRole())
                || isNotBlank(fields.getCompetitionName()));
    }

    private static boolean isImage(String mimeType) {
        return mimeType != null && mimeType.toLowerCase().startsWith("image/");
    }

    private static boolean isPdf(String mimeType) {
        return mimeType != null && "application/pdf".equalsIgnoreCase(mimeType);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static boolean isNotBlank(String value) {
        return value != null && !value.isBlank();
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }

    /** 图片识别源：签名 URL + 需清理的临时对象 key（原图直接签名时为 null） */
    private record ImageSource(String url, String tempObjectKey) {
    }
}
