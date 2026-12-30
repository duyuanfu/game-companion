package com.game.companion.modules.admin.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.game.companion.common.api.CommonResult;
import com.game.companion.common.exception.ApiException;
import com.game.companion.common.security.AuthGuard;
import com.game.companion.modules.admin.dto.GameCategorySaveDTO;
import com.game.companion.modules.companion.entity.CompanionSkill;
import com.game.companion.modules.companion.mapper.CompanionSkillMapper;
import com.game.companion.modules.game.entity.GameCategory;
import com.game.companion.modules.game.mapper.GameCategoryMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;

@RestController
@RequestMapping("/admin/game")
@RequiredArgsConstructor
@Tag(name = "管理后台游戏配置", description = "管理陪玩师技能可选的游戏品类")
public class AdminGameController {

    private final GameCategoryMapper gameCategoryMapper;
    private final CompanionSkillMapper companionSkillMapper;
    private final AuthGuard authGuard;

    @GetMapping("/list")
    @Operation(summary = "获取全部游戏品类（含已停用）")
    public CommonResult<List<GameCategory>> list() {
        authGuard.requireAdmin();
        List<GameCategory> list = gameCategoryMapper.selectList(
                new LambdaQueryWrapper<GameCategory>()
                        .orderByDesc(GameCategory::getSort)
                        .orderByAsc(GameCategory::getId));
        return CommonResult.success(list);
    }

    @PostMapping("/save")
    @Operation(summary = "新增或编辑游戏品类")
    public CommonResult<GameCategory> save(@Valid @RequestBody GameCategorySaveDTO dto) {
        authGuard.requireAdmin();
        String name = dto.getName().trim();
        LambdaQueryWrapper<GameCategory> duplicate = new LambdaQueryWrapper<GameCategory>()
                .eq(GameCategory::getName, name);
        if (dto.getId() != null) {
            duplicate.ne(GameCategory::getId, dto.getId());
        }
        if (gameCategoryMapper.selectCount(duplicate) > 0) {
            throw new ApiException("游戏名称已存在");
        }

        GameCategory category;
        if (dto.getId() == null) {
            category = new GameCategory();
            category.setCreateTime(LocalDateTime.now());
        } else {
            category = gameCategoryMapper.selectById(dto.getId());
            if (category == null) {
                throw new ApiException("游戏不存在或已被删除");
            }
        }
        category.setName(name);
        category.setIcon(dto.getIcon() == null ? null : dto.getIcon().trim());
        category.setSort(dto.getSort() == null ? 0 : dto.getSort());
        category.setIsActive(dto.getIsActive() != null && dto.getIsActive() == 0 ? 0 : 1);
        if (dto.getId() == null) {
            gameCategoryMapper.insert(category);
        } else {
            gameCategoryMapper.updateById(category);
        }
        return CommonResult.success(category);
    }

    @PostMapping("/delete")
    @Operation(summary = "删除游戏品类（已被陪玩师技能使用时禁止删除）")
    public CommonResult<String> delete(@RequestParam Long id) {
        authGuard.requireAdmin();
        GameCategory category = gameCategoryMapper.selectById(id);
        if (category == null) {
            return CommonResult.success("游戏已删除");
        }
        Long used = companionSkillMapper.selectCount(
                new LambdaQueryWrapper<CompanionSkill>()
                        .eq(CompanionSkill::getGameId, id)
                        .or()
                        .eq(CompanionSkill::getGameName, category.getName()));
        if (used != null && used > 0) {
            throw new ApiException("该游戏下已有陪玩师技能，无法删除，请改为停用");
        }
        gameCategoryMapper.deleteById(id);
        return CommonResult.success("删除成功");
    }
}
