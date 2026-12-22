package com.yumg.starter.modules.integrations.closet.application;

import com.yumg.starter.entities.Permission;
import com.yumg.starter.entities.Role;
import com.yumg.starter.modules.rbac.infrastructure.PermissionRepository;
import com.yumg.starter.modules.rbac.infrastructure.RoleRepository;
import java.util.List;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.stereotype.Component;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
@ConditionalOnProperty(prefix = "app.integrations.closet", name = "enabled", havingValue = "true")
public class ClosetPermissionBootstrap implements ApplicationRunner {
    private static final List<PermissionSeed> SEEDS = List.of(
            new PermissionSeed("closet:presets:read", "查看预设衣物与覆盖统计"),
            new PermissionSeed("closet:presets:write", "验证管理账号、加入、编辑和移除预设衣物"),
            new PermissionSeed("closet:onboarding:read", "查看引导封面"),
            new PermissionSeed("closet:onboarding:write", "上传、更换和移除引导封面"),
            new PermissionSeed("closet:looks:read", "查看精选整套与分类"),
            new PermissionSeed("closet:looks:write", "管理精选整套分类，上传、拼图、编辑、上架、下架和移除精选整套"),
            new PermissionSeed("closet:plays:read", "查看镜头玩法、分类与用量"),
            new PermissionSeed("closet:plays:write", "管理镜头玩法分类、提示词、封面、排序与上下架"),
            new PermissionSeed("closet:poses:read", "查看预设动作与敏感检查开关，预览文字检查"),
            new PermissionSeed("closet:poses:write", "新增、编辑、上架、下架和移除预设动作，从照片提取动作，修改敏感检查开关"),
            new PermissionSeed("closet:showcase:read", "查看官方素材"),
            new PermissionSeed("closet:showcase:write", "上传和编辑官方素材草稿"),
            new PermissionSeed("closet:showcase:publish", "发布或下架官方素材"),
            new PermissionSeed("closet:creation:read", "查看穿搭创作模板、模型能力与用量"),
            new PermissionSeed("closet:creation:write", "编辑穿搭创作草稿与模型能力"),
            new PermissionSeed("closet:creation:publish", "发布或下架穿搭创作模板"),
            new PermissionSeed("closet:billing:read", "查看收费设置、成本、订单、利润与用户权益"),
            new PermissionSeed("closet:billing:write", "管理收费设置、商品、兑换码、点数与权益"),
            new PermissionSeed("closet:user:read", "查看鱼搭业务用户、会话、便携链接与额度"),
            new PermissionSeed("closet:user:write", "创建鱼搭用户、管理状态角色会话与便携链接"),
            new PermissionSeed("closet:user:reset-password", "重置鱼搭业务用户密码"),
            new PermissionSeed("closet:user:delete", "注销鱼搭用户，立即永久删除已注销的账号"),
            new PermissionSeed("closet:registration:read", "查看鱼搭注册模式与邀请码"),
            new PermissionSeed("closet:registration:write", "修改注册模式、管理邀请码"),
            new PermissionSeed("closet:quota:write", "调整鱼搭业务用户额度"),
            new PermissionSeed("closet:insights:read", "查看鱼搭衣柜洞察与推荐 AI 指标"),
            new PermissionSeed("closet:ops:read", "查看鱼搭运维状态、邮件用量、监控规则、任务、操作日志与助手 token 预算"),
            new PermissionSeed("closet:security:read", "查看鱼搭安全审计时间线并执行防篡改校验"),
            new PermissionSeed("closet:models:read", "查看鱼搭模型调配"),
            new PermissionSeed("closet:models:write", "管理鱼搭模型服务商、模型和路由"),
            new PermissionSeed("closet:dashboard:read", "查看鱼搭汇总大屏"),
            new PermissionSeed("closet:exports:read", "导出鱼搭去标识数据"),
            new PermissionSeed("closet:templates:read", "查看鱼搭搭配模板"),
            new PermissionSeed("closet:templates:write", "审核鱼搭搭配模板"),
            new PermissionSeed("closet:samples:read", "查看鱼搭整套穿搭样本、统计与样本图片"),
            new PermissionSeed("closet:samples:write", "上传、编辑、提取、审核、生成模板草稿和删除整套穿搭样本"),
            new PermissionSeed("closet:styleterms:read", "查看鱼搭助手学到的待审核风格词"),
            new PermissionSeed("closet:styleterms:write", "批准或驳回鱼搭助手学到的风格词"),
            new PermissionSeed("closet:feedback:read", "查看鱼搭用户反馈"),
            new PermissionSeed("closet:feedback:write", "处理鱼搭用户反馈：改状态、回复、备注、删除，开关未登录反馈"),
            new PermissionSeed("closet:announcement:read", "查看鱼搭公告、数据统计与位置设置"),
            new PermissionSeed("closet:announcement:write", "新建、编辑、测试公告，上传配图，修改位置设置"),
            new PermissionSeed("closet:announcement:publish", "正式发布、撤下和删除鱼搭公告"),
            new PermissionSeed("closet:guest:read", "查看鱼搭游客体验的设置、展柜、快照、统计、访问记录与封禁名单"),
            new PermissionSeed("closet:guest:write", "修改游客体验开关与限流、绑定或解绑展柜账号、新增或解除封禁"),
            new PermissionSeed("closet:guest:publish", "发布游客快照、切换生效版本"),
            new PermissionSeed("closet:tryon:read", "查看实时试穿设置、策略、账户、用量与会话诊断"),
            new PermissionSeed("closet:tryon:write", "修改试穿设置、用户策略和账户调度，重置启动失败保护"),
            new PermissionSeed("closet:tryon:credentials", "登记运营账户、轮换和停用永久凭证"),
            new PermissionSeed("closet:tryon:probe", "探测运营账户余额与健康"),
            new PermissionSeed("closet:tryon:budget", "调整运营账户累计支出授权"),
            new PermissionSeed("closet:tryon:stop", "紧急停止试穿会话或账户全部会话"));
    private final PermissionRepository permissions;
    private final RoleRepository roles;
    public ClosetPermissionBootstrap(PermissionRepository permissions, RoleRepository roles) {
        this.permissions = permissions; this.roles = roles;
    }
    @Override @Transactional public void run(ApplicationArguments args) {
        Role superAdmin = roles.findByCode("SUPER_ADMIN").orElse(null);
        if (superAdmin == null) return;
        for (PermissionSeed seed : SEEDS) {
            Permission permission = permissions.findByCode(seed.code()).orElseGet(
                    () -> permissions.save(new Permission(seed.code(), seed.description())));
            superAdmin.grant(permission);
        }
        roles.save(superAdmin);
    }
    private record PermissionSeed(String code, String description) {}
}
