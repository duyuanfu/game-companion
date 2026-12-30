package com.game.companion.modules.admin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
@Schema(description = "管理后台游戏品类保存参数")
public class GameCategorySaveDTO {

    @Schema(description = "游戏ID，为空表示新增")
    private Long id;

    @NotBlank(message = "请填写游戏名称")
    @Size(max = 64, message = "游戏名称不能超过 64 个字符")
    @Schema(description = "游戏名称")
    private String name;

    @Size(max = 512, message = "图标地址不能超过 512 个字符")
    @Schema(description = "游戏图标地址")
    private String icon;

    @Schema(description = "排序权重，数字越大越靠前")
    private Integer sort;

    @Schema(description = "是否启用：0-停用 1-启用")
    private Integer isActive;
}
