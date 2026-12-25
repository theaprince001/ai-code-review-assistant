class CombinedProblems {
    void run(String userInput, QueryExecutor executor) {
        String sql = "SELECT id FROM users WHERE name = '" + userInput + "'"; executor.execute(sql); audit("SYNTHETIC_ONLY_TOKEN_DO_NOT_USE");
    }
}
