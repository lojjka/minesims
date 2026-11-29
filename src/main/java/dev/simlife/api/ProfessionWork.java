package dev.simlife.api;

/** Что профессия делает за один рабочий цикл (примерно раз в 8 секунд). */
@FunctionalInterface
public interface ProfessionWork {
    /**
     * @param town   город
     * @param level  уровень жителя (1..10)
     * @param factor множитель выработки: растёт с уровнем, падает при низком счастье
     */
    void work(TownView town, int level, float factor);
}
