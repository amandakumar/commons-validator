import com.github.javaparser.StaticJavaParser;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.NodeList;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.ArrayInitializerExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.VariableDeclarationExpr;
import com.github.javaparser.ast.stmt.BlockStmt;
import com.github.javaparser.ast.stmt.Statement;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class Ddmin {

    private static final Path PROJECT_ROOT = Path.of(
            "/Users/amandakumar/Desktop/cs6720proj/commons-validator"
    ).toAbsolutePath().normalize();

    private static final String DEFAULT_TEST_REL_PATH =
            "src/test/java/org/apache/commons/validator/routines/UrlValidatorTest.java";

    private static Path testFile;
    private static String testClassName;
    private static String testName = "testValidator276";
    private static String originalSource;
    private static String expectedFailureSignature = null;

    public static void main(String[] args) throws Exception {
        String testRelPath = DEFAULT_TEST_REL_PATH;

        if (args.length >= 2) {
            testRelPath = args[0].trim();
            testName = args[1].trim();
        } else if (args.length == 1 && !args[0].isBlank()) {
            testName = args[0].trim();
        }

        testFile = PROJECT_ROOT.resolve(testRelPath).normalize();
        testClassName = testFile.getFileName().toString().replace(".java", "");

        if (!Files.exists(testFile)) {
            System.out.println("ERROR: Could not find test file " + testFile);
            return;
        }

        System.out.println("==========================================");
        System.out.println("  TARGET TEST: " + testClassName + "#" + testName);
        System.out.println("==========================================\n");

        originalSource = Files.readString(testFile);

        try {
            CompilationUnit cu = StaticJavaParser.parse(originalSource);
            MethodDeclaration method = findTest(cu);
            BlockStmt body = method.getBody().orElseThrow();

            List<Statement> allStatements = new ArrayList<>(body.getStatements());
            List<Integer> removableIndices = new ArrayList<>();

            for (int i = 0; i < allStatements.size(); i++) {
                if (!isSetupOrAssignment(allStatements.get(i))) {
                    removableIndices.add(i);
                }
            }

            System.out.println("Total Method Statements: " + allStatements.size());
            System.out.println("Removable Statements:    " + removableIndices.size());

            // 1. Run unreduced test to capture the baseline failure signature
            List<Statement> initialCandidate = buildStatementCandidate(allStatements, removableIndices);
            String baselineOutput = runMavenAndGetOutput(initialCandidate);
            expectedFailureSignature = extractFailureSignature(baselineOutput);

            if (expectedFailureSignature == null) {
                System.out.println("ERROR: Original test passed or failed to compile on " + testName);
                return;
            }
            System.out.println("Captured Baseline Failure: " + expectedFailureSignature + "\n");

            // 2. Pass 1: Statement-level DDMIN
            System.out.println("--- Pass 1: Statement-Level Reduction ---");
            List<Integer> reducedIndices = ddminStatementIndices(allStatements, removableIndices);
            List<Statement> finalStatements = buildStatementCandidate(allStatements, reducedIndices);

            // 3. Pass 2: Array-element DDMIN (for ResultPair[] / String[] driven tests)
            int initialArrayElements = countArrayElements(finalStatements);
            if (initialArrayElements >= 2) {
                System.out.println("\n--- Pass 2: Array-Element Reduction ---");
                finalStatements = reduceArrayInitializers(finalStatements);
            }
            int finalArrayElements = countArrayElements(finalStatements);

            // 4. Save minimized test class artifact for SBFL evaluation
            String minimizedFileContent = buildFullFileContent(finalStatements);
            Path outputFile = Path.of("minimized_" + testName + ".java");
            Files.writeString(outputFile, minimizedFileContent);

            double stmtReductionPct = removableIndices.isEmpty() ? 0.0 :
                    100.0 * (removableIndices.size() - reducedIndices.size()) / removableIndices.size();
            double arrayReductionPct = initialArrayElements == 0 ? 0.0 :
                    100.0 * (initialArrayElements - finalArrayElements) / initialArrayElements;

            System.out.println("\n==========================================");
            System.out.println("DDMIN COMPLETE FOR: " + testClassName + "#" + testName);
            System.out.printf("Statements:     %d -> %d (%.1f%% removable reduction)%n",
                    allStatements.size(), finalStatements.size(), stmtReductionPct);
            if (initialArrayElements > 0) {
                System.out.printf("Array Elements: %d -> %d (%.1f%% reduction)%n",
                        initialArrayElements, finalArrayElements, arrayReductionPct);
            }
            System.out.println("Saved minimized test class to: " + outputFile.toAbsolutePath());
            System.out.println("==========================================\n");

        } finally {
            Files.writeString(testFile, originalSource);
            System.out.println("Restored original " + testFile.getFileName() + ".");
        }
    }

    private static boolean isSetupOrAssignment(Statement statement) {
        if (statement.isExpressionStmt()) {
            var expr = statement.asExpressionStmt().getExpression();
            if (expr.isVariableDeclarationExpr()) {
                return true;
            }
            if (expr.isAssignExpr()) {
                var target = expr.asAssignExpr().getTarget().toString().trim();
                return target.equals("validator") || target.equals("urlVal") || target.equals("urlValidator");
            }
        }
        return false;
    }

    private static List<Integer> ddminStatementIndices(List<Statement> allStatements, List<Integer> removableIndices) throws Exception {
        List<Integer> current = new ArrayList<>(removableIndices);
        int n = 2;

        while (current.size() >= 2) {
            List<int[]> partitions = partitionIndices(current.size(), n);
            boolean reduced = false;

            // Try removing each chunk
            for (int[] range : partitions) {
                List<Integer> candidate = new ArrayList<>();
                candidate.addAll(current.subList(0, range[0]));
                candidate.addAll(current.subList(range[1], current.size()));

                if (!candidate.isEmpty() && reproducesOriginalFailure(buildStatementCandidate(allStatements, candidate))) {
                    current = candidate;
                    n = Math.max(n - 1, 2);
                    reduced = true;
                    System.out.println("Statement reduction accepted: " + current.size() + " removable statements remain.");
                    break;
                }
            }
            if (reduced) continue;

            // Try keeping only each chunk
            for (int[] range : partitions) {
                List<Integer> candidate = new ArrayList<>(current.subList(range[0], range[1]));

                if (!candidate.isEmpty() && candidate.size() < current.size()
                        && reproducesOriginalFailure(buildStatementCandidate(allStatements, candidate))) {
                    current = candidate;
                    n = 2;
                    reduced = true;
                    System.out.println("Reduced to statement subset of size: " + current.size());
                    break;
                }
            }
            if (reduced) continue;

            if (n >= current.size()) break;
            n = Math.min(current.size(), n * 2);
        }

        return current;
    }

    private static List<Statement> reduceArrayInitializers(List<Statement> statements) throws Exception {
        List<Statement> working = cloneStatements(statements);

        for (int stmtIdx = 0; stmtIdx < working.size(); stmtIdx++) {
            Statement stmt = working.get(stmtIdx);
            if (!stmt.isExpressionStmt() || !stmt.asExpressionStmt().getExpression().isVariableDeclarationExpr()) {
                continue;
            }

            VariableDeclarationExpr varDecl = stmt.asExpressionStmt().getExpression().asVariableDeclarationExpr();
            for (int varIdx = 0; varIdx < varDecl.getVariables().size(); varIdx++) {
                VariableDeclarator vd = varDecl.getVariable(varIdx);
                if (vd.getInitializer().isEmpty() || !vd.getInitializer().get().isArrayInitializerExpr()) {
                    continue;
                }

                ArrayInitializerExpr initExpr = vd.getInitializer().get().asArrayInitializerExpr();
                List<Expression> allElements = new ArrayList<>(initExpr.getValues());
                if (allElements.size() < 2) {
                    continue;
                }

                String varName = vd.getNameAsString();
                System.out.println("Minimizing array '" + varName + "' (" + allElements.size() + " elements)...");

                List<Integer> currentIndices = new ArrayList<>();
                for (int k = 0; k < allElements.size(); k++) {
                    currentIndices.add(k);
                }

                int n = 2;
                while (currentIndices.size() >= 2) {
                    List<int[]> partitions = partitionIndices(currentIndices.size(), n);
                    boolean reduced = false;

                    for (int[] range : partitions) {
                        List<Integer> candidateIndices = new ArrayList<>();
                        candidateIndices.addAll(currentIndices.subList(0, range[0]));
                        candidateIndices.addAll(currentIndices.subList(range[1], currentIndices.size()));

                        List<Statement> candidateStmts = buildArrayCandidate(working, stmtIdx, varIdx, allElements, candidateIndices);
                        if (reproducesOriginalFailure(candidateStmts)) {
                            currentIndices = candidateIndices;
                            working = candidateStmts;
                            n = Math.max(n - 1, 2);
                            reduced = true;
                            System.out.println("Array '" + varName + "' reduced to " + currentIndices.size() + " elements.");
                            break;
                        }
                    }
                    if (reduced) continue;

                    for (int[] range : partitions) {
                        List<Integer> candidateIndices = new ArrayList<>(currentIndices.subList(range[0], range[1]));
                        if (candidateIndices.size() < currentIndices.size()) {
                            List<Statement> candidateStmts = buildArrayCandidate(working, stmtIdx, varIdx, allElements, candidateIndices);
                            if (reproducesOriginalFailure(candidateStmts)) {
                                currentIndices = candidateIndices;
                                working = candidateStmts;
                                n = 2;
                                reduced = true;
                                System.out.println("Array '" + varName + "' reduced to subset of " + currentIndices.size() + " elements.");
                                break;
                            }
                        }
                    }
                    if (reduced) continue;

                    if (n >= currentIndices.size()) break;
                    n = Math.min(currentIndices.size(), n * 2);
                }
            }
        }
        return working;
    }

    private static List<Statement> buildArrayCandidate(
            List<Statement> baseStatements,
            int targetStmtIdx,
            int targetVarIdx,
            List<Expression> allElements,
            List<Integer> activeElementIndices) {
        List<Statement> copy = cloneStatements(baseStatements);
        VariableDeclarationExpr varDecl = copy.get(targetStmtIdx)
                .asExpressionStmt()
                .getExpression()
                .asVariableDeclarationExpr();
        ArrayInitializerExpr initExpr = varDecl.getVariable(targetVarIdx)
                .getInitializer()
                .orElseThrow()
                .asArrayInitializerExpr();

        NodeList<Expression> newValues = new NodeList<>();
        for (int idx : activeElementIndices) {
            newValues.add(allElements.get(idx).clone());
        }
        initExpr.setValues(newValues);
        return copy;
    }

    private static int countArrayElements(List<Statement> statements) {
        int total = 0;
        for (Statement stmt : statements) {
            if (stmt.isExpressionStmt() && stmt.asExpressionStmt().getExpression().isVariableDeclarationExpr()) {
                for (VariableDeclarator vd : stmt.asExpressionStmt().getExpression().asVariableDeclarationExpr().getVariables()) {
                    if (vd.getInitializer().isPresent() && vd.getInitializer().get().isArrayInitializerExpr()) {
                        total += vd.getInitializer().get().asArrayInitializerExpr().getValues().size();
                    }
                }
            }
        }
        return total;
    }

    private static List<Statement> cloneStatements(List<Statement> statements) {
        List<Statement> copy = new ArrayList<>(statements.size());
        for (Statement st : statements) {
            copy.add(st.clone());
        }
        return copy;
    }

    private static List<int[]> partitionIndices(int totalSize, int n) {
        List<int[]> ranges = new ArrayList<>();
        int chunkCount = Math.min(n, totalSize);
        for (int i = 0; i < chunkCount; i++) {
            int start = i * totalSize / chunkCount;
            int end = (i + 1) * totalSize / chunkCount;
            ranges.add(new int[]{start, end});
        }
        return ranges;
    }

    private static List<Statement> buildStatementCandidate(List<Statement> allStatements, List<Integer> activeRemovableIndices) {
        List<Statement> candidate = new ArrayList<>();
        for (int i = 0; i < allStatements.size(); i++) {
            Statement stmt = allStatements.get(i);
            if (isSetupOrAssignment(stmt) || activeRemovableIndices.contains(i)) {
                candidate.add(stmt.clone());
            }
        }
        return candidate;
    }

    private static boolean reproducesOriginalFailure(List<Statement> candidateStatements) throws Exception {
        if (candidateStatements.isEmpty()) return false;
        String output = runMavenAndGetOutput(candidateStatements);
        String signature = extractFailureSignature(output);
        return expectedFailureSignature != null && expectedFailureSignature.equals(signature);
    }

    private static String runMavenAndGetOutput(List<Statement> candidateStatements) throws Exception {
        Files.writeString(testFile, buildFullFileContent(candidateStatements));

        String mvnCmd = "mvn test-compile test -o -Dmaven.main.skip=true -Drat.skip=true -Dcheckstyle.skip=true -Djacoco.skip=true -Dtest=" + testClassName + "#" + testName;
        boolean isWindows = System.getProperty("os.name").toLowerCase().contains("win");

        ProcessBuilder pb = isWindows
                ? new ProcessBuilder("cmd.exe", "/c", mvnCmd)
                : new ProcessBuilder("sh", "-c", mvnCmd);

        pb.directory(PROJECT_ROOT.toFile());
        pb.redirectErrorStream(true);

        Process process = pb.start();
        String output = new String(process.getInputStream().readAllBytes());
        process.waitFor();
        return output;
    }

    private static String extractFailureSignature(String mavenOutput) {
        if (mavenOutput.contains("COMPILATION ERROR")) {
            return null;
        }
        int marker = mavenOutput.indexOf("<<< FAILURE!");
        if (marker == -1) {
            marker = mavenOutput.indexOf("<<< ERROR!");
        }
        if (marker == -1) {
            return null;
        }

        String failureSection = mavenOutput.substring(marker);
        Pattern p = Pattern.compile("(AssertionFailedError|AssertionError|[\\w.$]+Exception|[\\w.$]+Error)(?::\\s*([^\\r\\n]+))?");
        Matcher m = p.matcher(failureSection);
        if (m.find()) {
            String type = m.group(1);
            String msg = m.group(2) != null ? m.group(2).trim() : "";
            return type + ":" + msg;
        }
        return "UnknownFailure";
    }

    private static String buildFullFileContent(List<Statement> candidateStatements) {
        CompilationUnit cu = StaticJavaParser.parse(originalSource);
        MethodDeclaration method = findTest(cu);
        BlockStmt body = method.getBody().orElseThrow();

        NodeList<Statement> statementList = new NodeList<>();
        for (Statement st : candidateStatements) {
            statementList.add(st.clone());
        }
        body.setStatements(statementList);
        return cu.toString();
    }

    private static MethodDeclaration findTest(CompilationUnit cu) {
        return cu.findAll(MethodDeclaration.class)
                .stream()
                .filter(m -> m.getNameAsString().equals(testName))
                .findFirst()
                .orElseThrow(() -> new RuntimeException("Test method not found: " + testName));
    }
}