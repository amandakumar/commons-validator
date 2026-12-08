import com.github.javaparser.StaticJavaParser;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.MethodDeclaration;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

public class SbflEvaluator {

    private static final Path PROJECT_ROOT = Path.of(
            "/Users/amandakumar/Desktop/cs6720proj/commons-validator"
    ).toAbsolutePath().normalize();

    private static final Path JACOCO_XML = PROJECT_ROOT.resolve("target/site/jacoco/jacoco.xml");

    private static final String DEFAULT_TEST_REL_PATH =
            "src/test/java/org/apache/commons/validator/routines/UrlValidatorTest.java";
    private static final String DEFAULT_TARGET_SOURCE = "UrlValidator.java";

    public static void main(String[] args) throws Exception {
        String testRelPath;
        String targetSourceFile;
        String failingTestName;
        int buggyLine;

        if (args.length >= 4) {
            testRelPath = args[0].trim();
            targetSourceFile = args[1].trim();
            failingTestName = args[2].trim();
            buggyLine = Integer.parseInt(args[3].trim());
        } else if (args.length == 2) {
            testRelPath = DEFAULT_TEST_REL_PATH;
            targetSourceFile = DEFAULT_TARGET_SOURCE;
            failingTestName = args[0].trim();
            buggyLine = Integer.parseInt(args[1].trim());
        } else {
            System.out.println("Usage: SbflEvaluator [<testFileRelativePath> <targetSourceFile>] <testMethodName> <buggyLineNumber>");
            return;
        }

        Path testFile = PROJECT_ROOT.resolve(testRelPath).normalize();
        String testClassName = testFile.getFileName().toString().replace(".java", "");
        Path minimizedTestFile = Path.of("minimized_" + failingTestName + ".java");

        if (!Files.exists(testFile)) {
            System.out.println("ERROR: Could not find test file " + testFile);
            return;
        }
        if (!Files.exists(minimizedTestFile)) {
            System.out.println("ERROR: Could not find " + minimizedTestFile.toAbsolutePath());
            return;
        }

        String originalTestSource = Files.readString(testFile);
        List<String> allTestMethods = extractTestMethodNames(originalTestSource);

        try {
            // 1. Collect per-test coverage for all PASSING tests in the test class
            Map<Integer, Integer> passingLineCounts = new HashMap<>();
            int passingTestCount = 0;

            System.out.println("[1/3] Collecting per-method passing coverage across " + (allTestMethods.size() - 1) + " tests in " + testClassName + "...");
            for (String mName : allTestMethods) {
                if (mName.equals(failingTestName)) continue;
                boolean passed = runMavenCoverage(testClassName + "#" + mName);
                if (passed) {
                    passingTestCount++;
                    for (int line : parseCoveredLines(JACOCO_XML, targetSourceFile)) {
                        passingLineCounts.merge(line, 1, Integer::sum);
                    }
                }
            }

            // 2. Collect coverage of ORIGINAL failing test
            System.out.println("[2/3] Running ORIGINAL failing test: " + testClassName + "#" + failingTestName + "...");
            Files.writeString(testFile, originalTestSource);
            boolean origPassed = runMavenCoverage(testClassName + "#" + failingTestName);
            if (origPassed) {
                System.out.println("WARNING: Original failing test unexpectedly passed!");
            }
            Set<Integer> origFailingLines = parseCoveredLines(JACOCO_XML, targetSourceFile);

            // 3. Collect coverage of MINIMIZED failing test
            System.out.println("[3/3] Running MINIMIZED failing test: " + testClassName + "#" + failingTestName + "...");
            Files.writeString(testFile, Files.readString(minimizedTestFile));
            boolean redPassed = runMavenCoverage(testClassName + "#" + failingTestName);
            if (redPassed) {
                System.out.println("WARNING: Minimized failing test unexpectedly passed!");
            }
            Set<Integer> reducedFailingLines = parseCoveredLines(JACOCO_XML, targetSourceFile);

            // 4. Compute Ochiai scores & ranks
            List<LineScore> origRanking = computeOchiaiRanking(passingLineCounts, origFailingLines);
            List<LineScore> reducedRanking = computeOchiaiRanking(passingLineCounts, reducedFailingLines);

            int origRank = getRankOfLine(origRanking, buggyLine);
            int reducedRank = getRankOfLine(reducedRanking, buggyLine);
            double origScore = getScoreOfLine(origRanking, buggyLine);
            double reducedScore = getScoreOfLine(reducedRanking, buggyLine);

            System.out.println("\n=======================================================");
            System.out.println("SBFL EVALUATION RESULTS (" + testClassName + "#" + failingTestName + " | " + targetSourceFile + ":" + buggyLine + ")");
            System.out.println("=======================================================");
            System.out.printf("Passing Tests Included: %d%n", passingTestCount);
            System.out.printf("Covered lines in %s (Original Failing): %d%n", targetSourceFile, origFailingLines.size());
            System.out.printf("Covered lines in %s (Reduced Failing):  %d%n", targetSourceFile, reducedFailingLines.size());
            System.out.println("-------------------------------------------------------");
            System.out.printf("Original Ochiai Score: %.4f  | Rank: %d / %d%n", origScore, origRank, origRanking.size());
            System.out.printf("Reduced  Ochiai Score: %.4f  | Rank: %d / %d%n", reducedScore, reducedRank, reducedRanking.size());
            System.out.printf("Rank Delta (Orig - Red): %+d%n", (origRank - reducedRank));
            System.out.println("-------------------------------------------------------");
            System.out.println("Top 5 Suspicious Lines (Reduced):");
            for (int i = 0; i < Math.min(5, reducedRanking.size()); i++) {
                LineScore ls = reducedRanking.get(i);
                System.out.printf("  #%d: Line %d (Ochiai = %.4f)%n", i + 1, ls.line, ls.score);
            }
            System.out.println("=======================================================\n");

        } finally {
            Files.writeString(testFile, originalTestSource);
            System.out.println("Restored original " + testFile.getFileName() + ".");
        }
    }

    private static List<String> extractTestMethodNames(String source) {
        CompilationUnit cu = StaticJavaParser.parse(source);
        List<String> names = new ArrayList<>();
        for (MethodDeclaration m : cu.findAll(MethodDeclaration.class)) {
            boolean hasTestAnnotation = m.getAnnotationByName("Test").isPresent();
            boolean isJUnit3Test = m.isPublic()
                    && m.getType().isVoidType()
                    && m.getNameAsString().startsWith("test")
                    && m.getParameters().isEmpty();
            if (hasTestAnnotation || isJUnit3Test) {
                names.add(m.getNameAsString());
            }
        }
        return names;
    }

    private static boolean runMavenCoverage(String testSelector) throws Exception {
        Files.deleteIfExists(PROJECT_ROOT.resolve("target/jacoco.exec"));
        Files.deleteIfExists(JACOCO_XML);

        String mvnCmd = "mvn test jacoco:report -o -Dmaven.main.skip=true -Drat.skip=true -Dcheckstyle.skip=true -Dmaven.test.failure.ignore=true -Dtest=" + testSelector;
        boolean isWindows = System.getProperty("os.name").toLowerCase().contains("win");

        ProcessBuilder pb = isWindows
                ? new ProcessBuilder("cmd.exe", "/c", mvnCmd)
                : new ProcessBuilder("sh", "-c", mvnCmd);

        pb.directory(PROJECT_ROOT.toFile());
        pb.redirectErrorStream(true);
        Process p = pb.start();
        String out = new String(p.getInputStream().readAllBytes());
        p.waitFor();

        if (!Files.exists(JACOCO_XML)) {
            throw new IllegalStateException("JaCoCo XML report was not generated for selector: " + testSelector + "\nMaven output:\n" + out);
        }

        return !out.contains("Tests run: 0") && out.contains("Failures: 0, Errors: 0");
    }

    private static Set<Integer> parseCoveredLines(Path xmlPath, String sourceFileName) throws Exception {
        Set<Integer> covered = new HashSet<>();
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);

        DocumentBuilder builder = factory.newDocumentBuilder();
        Document doc = builder.parse(new File(xmlPath.toString()));

        NodeList sourceFiles = doc.getElementsByTagName("sourcefile");
        for (int i = 0; i < sourceFiles.getLength(); i++) {
            Element sf = (Element) sourceFiles.item(i);
            if (sourceFileName.equals(sf.getAttribute("name"))) {
                NodeList lines = sf.getElementsByTagName("line");
                for (int j = 0; j < lines.getLength(); j++) {
                    Element line = (Element) lines.item(j);
                    int coveredInstructions = Integer.parseInt(line.getAttribute("ci"));
                    if (coveredInstructions > 0) {
                        covered.add(Integer.parseInt(line.getAttribute("nr")));
                    }
                }
            }
        }
        return covered;
    }

    private static List<LineScore> computeOchiaiRanking(Map<Integer, Integer> passingCounts, Set<Integer> failedLines) {
        Set<Integer> allExecuted = new HashSet<>(passingCounts.keySet());
        allExecuted.addAll(failedLines);

        List<LineScore> scores = new ArrayList<>();
        for (int line : allExecuted) {
            double ef = failedLines.contains(line) ? 1.0 : 0.0;
            double nf = failedLines.contains(line) ? 0.0 : 1.0;
            double ep = passingCounts.getOrDefault(line, 0);

            double denom = Math.sqrt((ef + nf) * (ef + ep));
            double ochiai = (denom == 0.0) ? 0.0 : ef / denom;
            scores.add(new LineScore(line, ochiai));
        }

        scores.sort((a, b) -> {
            int cmp = Double.compare(b.score, a.score);
            return (cmp != 0) ? cmp : Integer.compare(a.line, b.line);
        });
        return scores;
    }

    private static int getRankOfLine(List<LineScore> ranking, int targetLine) {
        double targetScore = getScoreOfLine(ranking, targetLine);
        if (targetScore == 0.0) return -1;
        int rank = 0;
        for (LineScore ls : ranking) {
            if (ls.score >= targetScore) {
                rank++;
            }
        }
        return (rank == 0) ? -1 : rank;
    }

    private static double getScoreOfLine(List<LineScore> ranking, int targetLine) {
        for (LineScore ls : ranking) {
            if (ls.line == targetLine) return ls.score;
        }
        return 0.0;
    }

    private static class LineScore {
        final int line;
        final double score;

        LineScore(int line, double score) {
            this.line = line;
            this.score = score;
        }
    }
}