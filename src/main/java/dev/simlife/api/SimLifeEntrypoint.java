package dev.simlife.api;

/**
 * Точка входа для модов: объявите в fabric.mod.json ключ "simlife":
 * <pre>"entrypoints": { "simlife": ["com.example.MyMod"] }</pre>
 * Метод вызывается один раз при запуске, здесь регистрируйте здания, профессии и материалы.
 */
public interface SimLifeEntrypoint {
    void register(SimLifeRegistry registry);
}
