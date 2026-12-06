package com.example.studentarchives.controller.Lzw;

import com.example.studentarchives.common.ApiResult;
import com.example.studentarchives.dto.Lzw.typerecommend.request.TypeRecommendRequest;
import com.example.studentarchives.dto.Lzw.typerecommend.response.TypeRecommendResponse;
import com.example.studentarchives.service.Lzw.ApplicationTypeRecommendService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 申报类型智能推荐控制器
 * <p>
 * 学生用一句话描述经历，返回 1~3 个最匹配的档案申报类型。
 */
@Slf4j
@RestController
@RequestMapping("/ai")
@RequiredArgsConstructor
public class AiTypeRecommendController {

    private final ApplicationTypeRecommendService applicationTypeRecommendService;

    @PostMapping("/type-recommend")
    public ApiResult<TypeRecommendResponse> recommend(
            @Valid @RequestBody TypeRecommendRequest body,
            @AuthenticationPrincipal Long userId) {
        return ApiResult.success(applicationTypeRecommendService.recommend(body.getDescription(), userId));
    }
}
