package com.example.studentarchives.dto.Lzw.achievement.request;

import lombok.Data;

import java.time.LocalDate;
import java.util.List;

/**
 * 成果墙证书保存请求（POST /achievements、PUT /achievements/{id}）
 * <p>
 * 成果墙是独立的证书集合：这里只维护证书本身的信息（名称/分类/时间/颁发单位/
 * 证书编号/等级/个人角色/证书文件），不创建任何申报记录。申报时从成果墙选择，
 * 由申报接口带出这些字段并生成 archives 记录。
 */
@Data
public class AchievementSaveRequest {

    /** 成果墙分类：honor/contest/research/completion/practice/other，默认 honor */
    private String category;

    /** 证书名称（必填） */
    private String title;

    /** 获得/颁发时间（yyyy-MM-dd） */
    private LocalDate eventAt;

    /** 可选：不传时按获得时间自动归集到覆盖该日期的学期 */
    private Long semesterId;

    /** 颁发单位 */
    private String issuer;

    /** 证书编号 */
    private String certificateNo;

    /** 获奖等级（字典 award_level 的 code） */
    private String awardLevel;

    /** 个人角色（字典 participant_role 的 code） */
    private String participantRole;

    /** 证书文件 ID 列表（至少 1 个） */
    private List<Long> evidenceFileIds;
}
