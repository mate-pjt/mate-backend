// gradle-safe가 메모리가 작은 머신에서만 붙인다.
// 테스트 JVM을 하나만 띄워 PostgreSQL 컨테이너도 하나만 뜨게 한다. CI(메모리 충분)에는 붙지 않는다.
gradle.taskGraph.whenReady {
    allTasks.filterIsInstance<Test>().forEach { it.maxParallelForks = 1 }
}
