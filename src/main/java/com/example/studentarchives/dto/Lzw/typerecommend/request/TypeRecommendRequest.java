package com.example.studentarchives.dto.Lzw.typerecommend.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 申报类型智能推荐请求
 */
@Data
public class TypeRecommendRequest {

    /** 学生对本人经历的一句话描述 */
    @NotBlank(message = "请描述你的经历")
    @Size(min = 4, max = 500, message = "描述长度需在 4~500 字之间")
    private String description;
}
