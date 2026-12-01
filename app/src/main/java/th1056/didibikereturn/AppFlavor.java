package th1056.didibikereturn;

/**
 * 构建风味常量（默认完整版；build.ps1 -Flavor noroot 时会在生成阶段自动覆盖为纯免 Root 分享版）。
 */
public final class AppFlavor {
    public static final boolean ENABLE_KERNELSU_MODE = true;
    public static final String FLAVOR_NAME = "Full (KernelSU + 免Root)";

    private AppFlavor() {}
}
