package com.example.studentarchives.service.Lzw;

import com.example.studentarchives.common.ResultCode;
import com.example.studentarchives.dto.Lzw.typerecommend.response.TypeRecommendResponse;
import com.example.studentarchives.entity.ai.AiGenerationLog;
import com.example.studentarchives.entity.foundation.ArchiveTypeConfig;
import com.example.studentarchives.entity.user.User;
import com.example.studentarchives.enums.APICallStatusEnum;
import com.example.studentarchives.enums.ArchiveTypeEnum;
import com.example.studentarchives.exception.BusinessException;
import com.example.studentarchives.repository.AiGenerationLogRepository;
import com.example.studentarchives.repository.ArchiveTypeConfigRepository;
import com.example.studentarchives.repository.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 申报类型智能推荐服务
 * <p>
 * 学生用一句话描述经历，结合本校评选说明与档案类型枚举，返回 1~3 个候选申报类型。
 * AI 不可用或返回结果无效时自动降级为关键词规则，始终返回候选，不阻塞申报流程。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ApplicationTypeRecommendService {

    /** 最多返回的候选数 */
    private static final int MAX_CANDIDATES = 3;
    /** AI 候选的最低置信度，低于该值丢弃 */
    private static final int MIN_CONFIDENCE = 60;
    /** 评选说明注入提示词的最大长度 */
    private static final int GUIDE_LIMIT = 200;
    /** 匹配理由最大展示长度 */
    private static final int REASON_LIMIT = 120;
    /** 描述长度限制 */
    private static final int MIN_DESCRIPTION_LENGTH = 4;
    private static final int MAX_DESCRIPTION_LENGTH = 500;
    /** AI 生成记录类型 */
    private static final String GENERATION_TYPE = "type_recommend";
    private static final String RELATED_TYPE = "archive_type";

    private static final String SYSTEM_PROMPT = """
            你是「学生成长档案」的申报类型推荐助手。用户会用一句话描述自己的经历，
            你需要从给定类型中选出最匹配的 1~3 个。
            规则：
            1. 只能使用给定 type 编码，禁止编造类型。
            2. 每个候选必须给出简短理由和 0~100 的置信度。
            3. 只输出合法 JSON，不要 Markdown 代码块，不要多余文字。
            输出格式：
            {"candidates":[{"type":"academic_competition","reason":"描述中包含竞赛、获奖","confidence":90}]}
            可选类型：
            """;

    /** 各档案类型的静态释义，避免学校未配置评选说明时模型缺少判断依据 */
    private static final Map<String, String> TYPE_HINTS = Map.ofEntries(
            Map.entry("academic_competition", "参加学科、科技、文体等竞赛，获得名次或参赛经历"),
            Map.entry("innovation_entrepreneurship", "大创项目、创业实践、创新项目、工作室"),
            Map.entry("academic_research", "科研项目、论文、专利、软件著作权、课题"),
            Map.entry("scholarship", "奖学金、助学金、励志奖学金"),
            Map.entry("honor_certificate", "荣誉称号、证书、表彰、优秀学生"),
            Map.entry("internship", "企业实习、岗位实践、兼职经历"),
            Map.entry("organization", "学生会、社团、班委等学生工作任职"),
            Map.entry("training_project", "课程实训、实验项目、项目训练"),
            Map.entry("social_practice", "志愿服务、支教、社会实践、公益活动"),
            Map.entry("book_review", "读书笔记、阅读心得、书评")
    );

    /** 关键词兜底规则 */
    private static final Map<String, List<String>> FALLBACK_KEYWORDS = Map.ofEntries(
            Map.entry("academic_competition", List.of("竞赛", "比赛", "获奖", "一等奖", "二等奖", "三等奖", "金奖", "银奖", "铜奖", "参赛")),
            Map.entry("innovation_entrepreneurship", List.of("创业", "创新", "大创", "项目", "公司", "工作室")),
            Map.entry("academic_research", List.of("科研", "论文", "专利", "软著", "课题", "立项", "发表")),
            Map.entry("scholarship", List.of("奖学金", "助学金", "励志")),
            Map.entry("honor_certificate", List.of("证书", "荣誉", "称号", "优秀", "先进", "表彰")),
            Map.entry("internship", List.of("实习", "公司", "岗位", "兼职", "工作")),
            Map.entry("organization", List.of("学生会", "社团", "班委", "部长", "主席", "干事", "任职")),
            Map.entry("training_project", List.of("实训", "课程设计", "实验", "项目训练")),
            Map.entry("social_practice", List.of("志愿", "支教", "社会实践", "下乡", "公益", "服务")),
            Map.entry("book_review", List.of("读书", "阅读", "书籍", "心得", "书评"))
    );

    /** 完全匹配不到关键词时返回的通用候选 */
    private static final List<ArchiveTypeEnum> GENERIC_TYPES = List.of(
            ArchiveTypeEnum.ACADEMIC_COMPETITION,
            ArchiveTypeEnum.ACADEMIC_RESEARCH,
            ArchiveTypeEnum.SOCIAL_PRACTICE
    );

    private final LlmClient llmClient;
    private final ObjectMapper objectMapper;
    private final UserRepository userRepository;
    private final ArchiveTypeConfigRepository archiveTypeConfigRepository;
    private final AiGenerationLogRepository generationLogRepository;

    public TypeRecommendResponse recommend(String description, Long userId) {
        String text = description == null ? "" : description.trim();
        if (text.length() < MIN_DESCRIPTION_LENGTH) {
            throw new BusinessException(ResultCode.PARAM_ERROR,
                    "请至少用 " + MIN_DESCRIPTION_LENGTH + " 个字描述你的经历");
        }
        if (text.length() > MAX_DESCRIPTION_LENGTH) {
            throw new BusinessException(ResultCode.PARAM_ERROR,
                    "描述不能超过 " + MAX_DESCRIPTION_LENGTH + " 字");
        }

        User user = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(ResultCode.TOKEN_INVALID, "用户不存在"));
        List<ArchiveTypeConfig> configs;
        try {
            configs = archiveTypeConfigRepository.findAllActiveBySchoolId(user.getSchoolId());
        } catch (Exception e) {
            log.warn("加载申报类型评选说明失败，改用静态类型释义：{}", e.getMessage());
            configs = Collections.emptyList();
        }

        List<TypeRecommendResponse.Candidate> candidates;
        boolean fallback = false;
        String tip;
        String model = null;
        int tokens = 0;
        int cost = 0;
        String output = null;
        String errorMessage = null;
        APICallStatusEnum callStatus = APICallStatusEnum.SUCCESS;

        try {
            LlmClient.ChatResult result = llmClient.chat(
                    List.of(new LlmClient.ChatMessage("system", buildSystemPrompt(configs)),
                            new LlmClient.ChatMessage("user", text)),
                    0.1, 400);
            model = result.model();
            tokens = result.totalTokens();
            cost = (int) result.generationTimeMs();
            output = result.content();
            candidates = parseCandidates(result.content());
            if (candidates.isEmpty()) {
                throw new IllegalStateException("模型未返回有效候选类型");
            }
            tip = "根据你的描述，推荐以下申报类型";
        } catch (Exception e) {
            log.warn("AI 申报类型推荐失败，降级关键词兜底：{}", e.getMessage());
            fallback = true;
            callStatus = APICallStatusEnum.FAILED;
            errorMessage = e.getMessage();
            KeywordRecommendResult keywordResult = keywordRecommend(text);
            candidates = keywordResult.candidates();
            output = writeJson(candidates);
            tip = keywordResult.matched()
                    ? "AI 暂时不可用，已按关键词为你匹配"
                    : "描述信息较少，可以先了解以下常见类型";
        }

        writeGenerationLog(userId, text, output, model, tokens, cost, callStatus, errorMessage);
        return TypeRecommendResponse.builder()
                .candidates(candidates)
                .fallback(fallback)
                .tip(tip)
                .build();
    }

    private String buildSystemPrompt(List<ArchiveTypeConfig> configs) {
        Map<String, ArchiveTypeConfig> configMap = configs.stream()
                .collect(Collectors.toMap(
                        config -> ArchiveTypeEnum.normalizeAlias(config.getArchiveType()),
                        config -> config,
                        (first, second) -> first));
        StringBuilder sb = new StringBuilder(SYSTEM_PROMPT);
        for (ArchiveTypeEnum type : ArchiveTypeEnum.values()) {
            sb.append("- ").append(type.getValue()).append("（").append(type.getLabel()).append("）：")
                    .append(TYPE_HINTS.getOrDefault(type.getValue(), type.getLabel()));
            ArchiveTypeConfig config = configMap.get(type.getValue());
            if (config != null && config.getEvaluateDesc() != null && !config.getEvaluateDesc().isBlank()) {
                sb.append("；评选说明：").append(truncate(config.getEvaluateDesc(), GUIDE_LIMIT));
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    private List<TypeRecommendResponse.Candidate> parseCandidates(String content) {
        String json = extractJson(content);
        if (json == null) {
            return Collections.emptyList();
        }
        try {
            JsonNode root = objectMapper.readTree(json);
            JsonNode array = root.isArray() ? root : root.path("candidates");
            if (!array.isArray()) {
                return Collections.emptyList();
            }
            Map<String, TypeRecommendResponse.Candidate> unique = new LinkedHashMap<>();
            for (JsonNode node : array) {
                ArchiveTypeEnum type = resolveType(node.path("type").asText(null));
                if (type == null) {
                    continue;
                }
                int confidence = readConfidence(node.path("confidence"));
                if (confidence < MIN_CONFIDENCE) {
                    continue;
                }
                String reason = node.path("reason").asText("").trim();
                if (reason.isEmpty()) {
                    reason = "与你的描述较为匹配";
                }
                TypeRecommendResponse.Candidate candidate = TypeRecommendResponse.Candidate.builder()
                        .type(type.getValue())
                        .typeLabel(type.getLabel())
                        .reason(truncate(reason, REASON_LIMIT))
                        .confidence(confidence)
                        .build();
                TypeRecommendResponse.Candidate existing = unique.get(type.getValue());
                if (existing == null || existing.getConfidence() < confidence) {
                    unique.put(type.getValue(), candidate);
                }
            }
            return unique.values().stream()
                    .sorted(Comparator.comparingInt(TypeRecommendResponse.Candidate::getConfidence).reversed())
                    .limit(MAX_CANDIDATES)
                    .collect(Collectors.toList());
        } catch (Exception e) {
            log.warn("解析申报类型推荐 JSON 失败：{}", content);
            return Collections.emptyList();
        }
    }

    private String extractJson(String content) {
        if (content == null || content.isBlank()) {
            return null;
        }
        String text = content.trim();
        if (text.startsWith("```")) {
            int firstLineEnd = text.indexOf('\n');
            if (firstLineEnd >= 0) {
                text = text.substring(firstLineEnd + 1);
            }
            int fenceEnd = text.lastIndexOf("```");
            if (fenceEnd >= 0) {
                text = text.substring(0, fenceEnd);
            }
        }
        int objectStart = text.indexOf('{');
        int objectEnd = text.lastIndexOf('}');
        if (objectStart >= 0 && objectEnd > objectStart) {
            return text.substring(objectStart, objectEnd + 1);
        }
        int arrayStart = text.indexOf('[');
        int arrayEnd = text.lastIndexOf(']');
        if (arrayStart >= 0 && arrayEnd > arrayStart) {
            return text.substring(arrayStart, arrayEnd + 1);
        }
        return null;
    }

    private ArchiveTypeEnum resolveType(String rawType) {
        if (rawType == null || rawType.isBlank()) {
            return null;
        }
        String value = rawType.trim();
        ArchiveTypeEnum type = ArchiveTypeEnum.of(value);
        if (type != null) {
            return type;
        }
        for (ArchiveTypeEnum item : ArchiveTypeEnum.values()) {
            if (item.getLabel().equals(value)) {
                return item;
            }
        }
        return null;
    }

    private int readConfidence(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return MIN_CONFIDENCE;
        }
        try {
            double value = node.isNumber()
                    ? node.asDouble()
                    : Double.parseDouble(node.asText().replace("%", "").trim());
            if (value > 0 && value <= 1) {
                value *= 100;
            }
            return (int) Math.round(Math.max(0, Math.min(100, value)));
        } catch (Exception e) {
            return MIN_CONFIDENCE;
        }
    }

    private KeywordRecommendResult keywordRecommend(String text) {
        List<TypeRecommendResponse.Candidate> list = new ArrayList<>();
        for (ArchiveTypeEnum type : ArchiveTypeEnum.values()) {
            List<String> keywords = FALLBACK_KEYWORDS.getOrDefault(type.getValue(), Collections.emptyList());
            int hits = 0;
            String matched = null;
            for (String keyword : keywords) {
                if (text.contains(keyword)) {
                    hits++;
                    if (matched == null) {
                        matched = keyword;
                    }
                }
            }
            if (hits > 0) {
                list.add(TypeRecommendResponse.Candidate.builder()
                        .type(type.getValue())
                        .typeLabel(type.getLabel())
                        .reason("描述中包含「" + matched + "」等关键词")
                        .confidence(Math.min(90, MIN_CONFIDENCE + hits * 8))
                        .build());
            }
        }
        if (list.isEmpty()) {
            for (ArchiveTypeEnum type : GENERIC_TYPES) {
                list.add(TypeRecommendResponse.Candidate.builder()
                        .type(type.getValue())
                        .typeLabel(type.getLabel())
                        .reason("描述信息较少，可先了解该类型")
                        .confidence(MIN_CONFIDENCE)
                        .build());
            }
            return new KeywordRecommendResult(list, false);
        }
        List<TypeRecommendResponse.Candidate> limited = list.stream()
                .sorted(Comparator.comparingInt(TypeRecommendResponse.Candidate::getConfidence).reversed())
                .limit(MAX_CANDIDATES)
                .collect(Collectors.toList());
        return new KeywordRecommendResult(limited, true);
    }

    private record KeywordRecommendResult(List<TypeRecommendResponse.Candidate> candidates, boolean matched) {
    }

    private void writeGenerationLog(Long userId, String input, String output, String model,
                                    int tokens, int cost, APICallStatusEnum callStatus, String errorMessage) {
        try {
            AiGenerationLog generationLog = new AiGenerationLog();
            generationLog.setUserId(userId);
            generationLog.setGenerationType(GENERATION_TYPE);
            generationLog.setRelatedType(RELATED_TYPE);
            generationLog.setInputData(writeJson(Map.of("description", input)));
            generationLog.setOutputContent(output == null ? "" : output);
            generationLog.setModelName(model);
            generationLog.setPromptVersion("v1");
            generationLog.setTokenUsage(tokens);
            generationLog.setGenerationTimeMs(cost);
            generationLog.setCallStatus(callStatus.getValue());
            generationLog.setErrorMsg(errorMessage == null ? null : truncate(errorMessage, 1000));
            generationLog.setIsUsed(1);
            generationLogRepository.save(generationLog);
        } catch (Exception e) {
            log.warn("写入 AI 申报类型推荐日志失败：{}", e.getMessage());
        }
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            return "{}";
        }
    }

    private String truncate(String text, int limit) {
        String trimmed = text.replaceAll("\\s+", " ").trim();
        return trimmed.length() <= limit ? trimmed : trimmed.substring(0, limit) + "…";
    }
}
