package com.example.studentarchives.service.Fmy;

import com.example.studentarchives.common.ResultCode;
import com.example.studentarchives.dto.Fmy.autoaudit.request.AutoAuditConfigUpdateRequest;
import com.example.studentarchives.dto.Fmy.autoaudit.request.AutoAuditItemRequest;
import com.example.studentarchives.dto.Fmy.autoaudit.response.AutoAuditConfigResponse;
import com.example.studentarchives.dto.Fmy.autoaudit.response.AutoAuditItemResponse;
import com.example.studentarchives.dto.Fmy.autoaudit.response.AutoAuditOptionItem;
import com.example.studentarchives.entity.approval.AutoAuditConfig;
import com.example.studentarchives.entity.approval.AutoAuditItem;
import com.example.studentarchives.enums.ArchiveTypeEnum;
import com.example.studentarchives.enums.AwardTypeEnum;
import com.example.studentarchives.exception.BusinessException;
import com.example.studentarchives.repository.AutoAuditConfigRepository;
import com.example.studentarchives.repository.AutoAuditItemRepository;
import com.example.studentarchives.service.common.AdminAuthService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 自动审核（免审）配置服务
 * <p>
 * 管理端在「审批流程配置」中维护：一个校内总开关 + 免审申报类型清单。
 * 开关开启后，清单内的申报在学生提交时由 {@code ApprovalSubmitService} 直接置为已通过，
 * 不再生成待审核任务；未勾选的申报保持原审批流。
 * <p>
 * 配置按学校隔离（schoolId 统一取自当前登录管理员），权限码复用
 * {@code approval:flow:manage}，与审批流程配置模块保持一致。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AutoAuditConfigService {

    /** 与审批流程配置共用的权限码 */
    private static final String PERMISSION = "approval:flow:manage";

    /** 业务类型：档案申报 */
    public static final String TYPE_ARCHIVE = "Archive";
    /** 业务类型：奖项申报 */
    public static final String TYPE_AWARD = "AwardApplication";
    /** 业务类型：职业生涯规划 */
    public static final String TYPE_CAREER_PLAN = "CareerPlan";

    private static final String LABEL_ARCHIVE = "档案申报";
    private static final String LABEL_AWARD = "奖项申报";
    private static final String LABEL_CAREER_PLAN = "职业生涯规划";

    private final AutoAuditConfigRepository configRepository;
    private final AutoAuditItemRepository itemRepository;
    private final AdminAuthService adminAuthService;

    // ==================== 管理端配置读写 ====================

    /** 获取本校自动审核配置（总开关 + 已勾选类型 + 全部可选项） */
    @Transactional(readOnly = true)
    public AutoAuditConfigResponse getConfig(Long userId) {
        adminAuthService.requireAdminOrPermission(userId, PERMISSION);
        Long schoolId = adminAuthService.getOperatorSchoolId(userId);
        AutoAuditConfig config = configRepository.findBySchoolId(schoolId).orElse(null);
        return buildResponse(schoolId, config != null ? config.getEnabled() : 0);
    }

    /**
     * 保存本校自动审核配置（全量覆盖）
     * <p>
     * 开关开启时至少需勾选一个申报类型，否则与关闭无差异，直接拒绝便于前端提示；
     * 勾选项按 (businessType, businessSubType) 去重，且必须属于枚举内的合法类型。
     */
    @Transactional
    public AutoAuditConfigResponse saveConfig(Long userId, AutoAuditConfigUpdateRequest request) {
        adminAuthService.requireAdminOrPermission(userId, PERMISSION);
        Long schoolId = adminAuthService.getOperatorSchoolId(userId);

        Integer enabled = request.getEnabled();
        if (enabled == null || (enabled != 0 && enabled != 1)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "enabled 仅支持 0=关闭 1=开启");
        }

        List<AutoAuditItem> items = normalizeItems(request.getItems());
        if (enabled == 1 && items.isEmpty()) {
            throw new BusinessException(ResultCode.PARAM_MISSING, "开启自动审核时至少选择一个申报类型");
        }

        AutoAuditConfig config = configRepository.findBySchoolId(schoolId).orElse(null);
        if (config == null) {
            config = new AutoAuditConfig();
            config.setSchoolId(schoolId);
            config.setCreatedBy(userId);
        }
        config.setEnabled(enabled);
        configRepository.save(config);

        // 全量覆盖：先软删除本校旧勾选，再写入本次勾选
        itemRepository.softDeleteBySchoolId(schoolId, LocalDateTime.now());
        items.forEach(item -> {
            item.setSchoolId(schoolId);
            itemRepository.save(item);
        });

        log.info("保存自动审核配置: schoolId={}, enabled={}, itemCount={}, operatorId={}",
                schoolId, enabled, items.size(), userId);
        return buildResponse(schoolId, enabled);
    }

    // ==================== 提交时判定 ====================

    /**
     * 某次提交是否命中自动审核：开关开启且该 (业务类型, 业务子类型) 已被勾选免审。
     *
     * @param schoolId        申报人所属学校
     * @param businessType    Archive / AwardApplication / CareerPlan
     * @param businessSubType 档案类型/奖项类型编码，CareerPlan 传 null
     */
    @Transactional(readOnly = true)
    public boolean isAutoApproved(Long schoolId, String businessType, String businessSubType) {
        if (schoolId == null || businessType == null) {
            return false;
        }
        boolean enabled = configRepository.findBySchoolId(schoolId)
                .map(c -> Integer.valueOf(1).equals(c.getEnabled()))
                .orElse(false);
        if (!enabled) {
            return false;
        }
        String subType = normalizeSubType(businessSubType);
        return itemRepository.findBySchoolId(schoolId).stream()
                .anyMatch(i -> Objects.equals(i.getBusinessType(), businessType)
                        && Objects.equals(normalizeSubType(i.getBusinessSubType()), subType));
    }

    /**
     * 自动审核配置的维护人（自动审核产生的审核记录优先记在其实校级管理员名下，
     * 无校级管理员时回退到该维护人，保证审核历史可追溯且能关联到真实用户）。
     */
    @Transactional(readOnly = true)
    public Long resolveOperatorId(Long schoolId) {
        if (schoolId == null) {
            return null;
        }
        return configRepository.findBySchoolId(schoolId)
                .map(AutoAuditConfig::getCreatedBy)
                .orElse(null);
    }

    // ==================== 私有辅助 ====================

    /** 校验并转换勾选项：去空白、去重、类型合法性；CareerPlan 强制子类型为 null */
    private List<AutoAuditItem> normalizeItems(List<AutoAuditItemRequest> requests) {
        if (requests == null || requests.isEmpty()) {
            return List.of();
        }
        Set<String> seen = new HashSet<>();
        List<AutoAuditItem> items = new ArrayList<>();
        for (AutoAuditItemRequest req : requests) {
            String businessType = req.getBusinessType() != null ? req.getBusinessType().trim() : null;
            String subType = normalizeSubType(req.getBusinessSubType());
            validateType(businessType, subType);
            if (TYPE_CAREER_PLAN.equals(businessType)) {
                subType = null;
            }
            if (!seen.add(businessType + "|" + (subType == null ? "" : subType))) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "申报类型重复: " + labelOf(businessType, subType));
            }
            AutoAuditItem item = new AutoAuditItem();
            item.setBusinessType(businessType);
            item.setBusinessSubType(subType);
            items.add(item);
        }
        return items;
    }

    /** 申报类型合法性校验：三大业务类型 + 档案/奖项类型编码必须在枚举内 */
    private void validateType(String businessType, String subType) {
        if (TYPE_ARCHIVE.equals(businessType)) {
            if (subType == null || ArchiveTypeEnum.of(subType) == null) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "档案类型编码不合法: " + subType);
            }
            return;
        }
        if (TYPE_AWARD.equals(businessType)) {
            if (subType == null || AwardTypeEnum.of(subType) == null) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "奖项类型编码不合法: " + subType);
            }
            return;
        }
        if (TYPE_CAREER_PLAN.equals(businessType)) {
            return;
        }
        throw new BusinessException(ResultCode.PARAM_ERROR, "businessType 仅支持 Archive/AwardApplication/CareerPlan");
    }

    private String normalizeSubType(String subType) {
        return (subType == null || subType.isBlank()) ? null : subType.trim();
    }

    /** 组装响应：已勾选项 + 全量可选项（含 selected 标记） */
    private AutoAuditConfigResponse buildResponse(Long schoolId, Integer enabled) {
        Set<String> selectedKeys = itemRepository.findBySchoolId(schoolId).stream()
                .map(i -> i.getBusinessType() + "|" + (normalizeSubType(i.getBusinessSubType()) == null
                        ? "" : normalizeSubType(i.getBusinessSubType())))
                .collect(Collectors.toSet());

        List<AutoAuditOptionItem> options = new ArrayList<>();
        for (ArchiveTypeEnum e : ArchiveTypeEnum.values()) {
            options.add(option(TYPE_ARCHIVE, e.getValue(), e.getLabel(), selectedKeys));
        }
        for (AwardTypeEnum e : AwardTypeEnum.values()) {
            options.add(option(TYPE_AWARD, e.getValue(), e.getLabel(), selectedKeys));
        }
        options.add(option(TYPE_CAREER_PLAN, null, LABEL_CAREER_PLAN, selectedKeys));

        List<AutoAuditItemResponse> items = options.stream()
                .filter(o -> Boolean.TRUE.equals(o.getSelected()))
                .map(o -> AutoAuditItemResponse.builder()
                        .businessType(o.getBusinessType())
                        .businessTypeLabel(o.getBusinessTypeLabel())
                        .businessSubType(o.getBusinessSubType())
                        .typeLabel(o.getTypeLabel())
                        .build())
                .collect(Collectors.toList());

        return AutoAuditConfigResponse.builder()
                .enabled(enabled != null ? enabled : 0)
                .items(items)
                .options(options)
                .build();
    }

    private AutoAuditOptionItem option(String businessType, String subType, String typeLabel,
                                       Set<String> selectedKeys) {
        String key = businessType + "|" + (subType == null ? "" : subType);
        return AutoAuditOptionItem.builder()
                .businessType(businessType)
                .businessTypeLabel(businessTypeLabel(businessType))
                .businessSubType(subType)
                .typeLabel(typeLabel)
                .selected(selectedKeys.contains(key))
                .build();
    }

    private String businessTypeLabel(String businessType) {
        return switch (businessType) {
            case TYPE_ARCHIVE -> LABEL_ARCHIVE;
            case TYPE_AWARD -> LABEL_AWARD;
            case TYPE_CAREER_PLAN -> LABEL_CAREER_PLAN;
            default -> businessType;
        };
    }

    private String labelOf(String businessType, String subType) {
        if (TYPE_ARCHIVE.equals(businessType)) {
            ArchiveTypeEnum e = ArchiveTypeEnum.of(subType);
            return e != null ? e.getLabel() : subType;
        }
        if (TYPE_AWARD.equals(businessType)) {
            AwardTypeEnum e = AwardTypeEnum.of(subType);
            return e != null ? e.getLabel() : subType;
        }
        return LABEL_CAREER_PLAN;
    }
}
