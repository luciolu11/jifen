package com.lys.points.architecture;

import com.lys.points.application.AdminAppService;
import com.lys.points.domain.account.PointAccount;
import com.lys.points.domain.bucket.PointBucket;
import com.lys.points.domain.ledger.LedgerEngine;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * 架构约束测试。
 * <p>
 * 这些规则写在文档里只是建议，写成测试才是约束。分层依赖、单一记账入口这类规定
 * 靠人工 review 守不住——违反它们的代码往往在当时看起来是「最快的做法」。
 */
class ArchitectureTest {

    private static JavaClasses classes;

    @BeforeAll
    static void importClasses() {
        classes = new ClassFileImporter()
                .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages("com.lys.points");
    }

    @Test
    @DisplayName("领域层不依赖基础设施层")
    void domainDoesNotDependOnInfrastructure() {
        noClasses().that().resideInAPackage("..domain..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "..infrastructure..", "..interfaces..", "..application..", "..job..")
                .check(classes);
    }

    /**
     * 领域层不引入框架，是为了让记账逻辑能脱离容器测试。
     * 一旦允许 @Component，很快就会有人在领域对象里注入 Service，
     * 那时再想用纯 JUnit 覆盖记账就不可能了。
     */
    @Test
    @DisplayName("领域层不依赖 Spring 与 MyBatis")
    void domainIsFrameworkFree() {
        noClasses().that().resideInAPackage("..domain..")
                .should().dependOnClassesThat().resideInAnyPackage(
                        "org.springframework..", "org.apache.ibatis..", "jakarta.servlet..")
                .check(classes);
    }

    @Test
    @DisplayName("接口层不直接使用 Mapper，必须经过应用层或仓储")
    void controllersDoNotTouchMappersDirectly() {
        noClasses().that().resideInAPackage("..interfaces.openapi..")
                .should().dependOnClassesThat().resideInAPackage("..persistence.mapper..")
                .check(classes);
    }

    @Test
    @DisplayName("仓储在领域层只以接口形式存在，实现留在基础设施层")
    void repositoriesAreInterfacesInDomain() {
        classes().that().resideInAPackage("..domain.repository..")
                .should().beInterfaces()
                .check(classes);
    }

    /**
     * 这条是全部架构规则里最关键的一条。
     * 新人加功能时最自然的做法就是直接调 {@code account.debit()} 或 {@code bucketMapper.update()}，
     * 那样「先锁账户 → 再动桶 → 再记流水 → 校验不变式」这条顺序就有了第二处实现，
     * 而记账错误恰恰都发生在第二处实现里。人的自觉靠不住，只能靠 CI 拦。
     */
    @Test
    @DisplayName("余额搬运方法只能被 LedgerEngine 调用")
    void onlyLedgerEngineMovesBalances() {
        ArchRule accountRule = methods()
                .that().areDeclaredIn(PointAccount.class)
                .and().haveNameMatching("credit|debit|hold|release|settleFrozen")
                .should().onlyBeCalled().byClassesThat().belongToAnyOf(LedgerEngine.class)
                .because("账户余额只能经由记账引擎变更");
        accountRule.check(classes);

        ArchRule bucketRule = methods()
                .that().areDeclaredIn(PointBucket.class)
                .and().haveNameMatching(
                        "credit|debit|hold|release|settle|expireAvailable|expireFrozen"
                                + "|revertCredit|revertDebit")
                .should().onlyBeCalled().byClassesThat().belongToAnyOf(LedgerEngine.class)
                .because("桶金额只能经由记账引擎变更");
        bucketRule.check(classes);
    }

    /**
     * 余额 setter 绕过了所有不变式校验，只有对账修复工具有理由用它——
     * 修复的本质就是「按桶重算并覆盖账户」，走不了正常记账路径。
     */
    @Test
    @DisplayName("余额字段的 setter 只对修复工具开放")
    void balanceSettersAreReservedForRepairTool() {
        methods()
                .that().areDeclaredIn(PointAccount.class)
                .and().haveNameMatching("setTotalBalance|setAvailableBalance|setFrozenBalance")
                .should().onlyBeCalled().byClassesThat().belongToAnyOf(AdminAppService.class)
                .because("直接赋值会跳过不变式校验，仅允许对账修复使用")
                .check(classes);
    }

    @Test
    @DisplayName("业务代码不直接调用 Instant.now()，时间一律来自注入的 Clock")
    void noDirectSystemTimeAccess() {
        noClasses().that().resideInAnyPackage("..domain..", "..application..", "..job..")
                .and().haveSimpleNameNotEndingWith("RepositoryImpl")
                .should().callMethod(System.class, "currentTimeMillis")
                .because("时间必须可控，否则过期与超时逻辑无法测试")
                .check(classes);
    }

    @Test
    @DisplayName("Mapper 只能是接口，禁止出现实现类")
    void mappersAreInterfaces() {
        classes().that().resideInAPackage("..persistence.mapper..")
                .should().beInterfaces()
                .check(classes);
    }

    @Test
    @DisplayName("应用层不依赖接口层，避免出现反向依赖")
    void applicationDoesNotDependOnInterfacesLayer() {
        noClasses().that().resideInAPackage("..application..")
                .should().dependOnClassesThat().resideInAPackage("..interfaces..")
                .check(classes);
    }
}
