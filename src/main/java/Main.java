import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Scanner;
import java.util.Set;
import java.io.IOException;
import java.io.PrintWriter;
import org.jline.reader.Candidate;
import org.jline.reader.Completer;
import org.jline.reader.LineReader;
import org.jline.reader.LineReaderBuilder;
import org.jline.reader.ParsedLine;
import org.jline.reader.impl.DefaultParser;
import org.jline.terminal.Terminal;
import org.jline.terminal.TerminalBuilder;

public class Main {
    private static String lastPrefix = "";
    private static long lastTabTime = 0;
    private static final Set<String> BUILTINS = Set.of("echo", "exit", "type", "pwd", "cd", "complete", "jobs");
    private static final Map<String, String> completionSpecs = new HashMap<>();
    private static final List<long[]> backgroundJobs = new ArrayList<>(); // keep pid tracking
    private static int nextJobNumber = 1;

    // New: proper job records
    record JobRecord(int jobNumber, long pid, String commandStr, Process process) {
    }

    private static final List<JobRecord> jobs = new ArrayList<>();

    public static void main(String[] args) throws Exception {

        // Track state outside the completer
        final String[] lastWord = { "" };
        final boolean[] waitingForSecondTab = { false };

        Completer completer = (reader, line, candidates) -> {
            String word = line.word();
            int wordIndex = line.wordIndex();

            // If we're completing the first word (command), use executable completion
            if (wordIndex == 0) {
                List<String> matches = new ArrayList<>();

                for (String builtin : BUILTINS) {
                    if (builtin.startsWith(word)) {
                        matches.add(builtin);
                    }
                }

                matches.addAll(getMatchingExecutables(word));
                matches = matches.stream().distinct().sorted().toList();

                if (matches.isEmpty()) {
                    reader.getTerminal().puts(org.jline.utils.InfoCmp.Capability.bell);
                    reader.getTerminal().flush();
                    waitingForSecondTab[0] = false;
                    return;
                }

                if (matches.size() == 1) {
                    candidates.add(new Candidate(
                            matches.get(0), matches.get(0), null, null, null, null, true));
                    waitingForSecondTab[0] = false;
                    lastWord[0] = "";
                    return;
                }

                // Multiple matches: find LCP
                String lcp = matches.get(0);
                for (String match : matches) {
                    while (!match.startsWith(lcp)) {
                        lcp = lcp.substring(0, lcp.length() - 1);
                    }
                }

                if (lcp.length() > word.length()) {
                    String lcpFinal = lcp;
                    candidates.add(new Candidate(
                            lcpFinal, lcpFinal, null, null, null, null, false));
                    waitingForSecondTab[0] = false;
                    lastWord[0] = "";
                } else {
                    if (waitingForSecondTab[0] && lastWord[0].equals(word)) {
                        reader.getTerminal().writer().println();
                        reader.getTerminal().writer().println(String.join("  ", matches));
                        reader.getTerminal().writer().flush();
                        reader.callWidget(LineReader.REDRAW_LINE);
                        reader.callWidget(LineReader.REDISPLAY);
                        waitingForSecondTab[0] = false;
                    } else {
                        reader.getTerminal().puts(org.jline.utils.InfoCmp.Capability.bell);
                        reader.getTerminal().flush();
                        waitingForSecondTab[0] = true;
                        lastWord[0] = word;
                    }
                }

            } else {
                // Completing an argument: do filename completion
                String command = line.words().get(0);
                String spec = completionSpecs.get(command);

                if (spec != null) {
                    try {
                        String currentWord = word;
                        List<String> words = line.words();
                        // argv[3] is the previous word; if completing the first arg, previous word is
                        // the command
                        String prevWord = (wordIndex > 1) ? words.get(wordIndex - 1) : command;

                        String compLine = line.line();
                        int compPoint = line.cursor();

                        ProcessBuilder pb = new ProcessBuilder(spec, command, currentWord, prevWord);
                        pb.redirectErrorStream(true);
                        pb.environment().put("COMP_LINE", compLine);
                        pb.environment().put("COMP_POINT", String.valueOf(compPoint));

                        Process process = pb.start();
                        String output = new String(process.getInputStream().readAllBytes()).trim();
                        process.waitFor();

                        if (output.isEmpty())
                            return;

                        List<String> scriptCandidates = Arrays.stream(output.split("\n"))
                                .map(String::trim)
                                .filter(s -> !s.isEmpty())
                                .sorted()
                                .toList();

                        if (scriptCandidates.size() == 1) {
                            candidates.add(new Candidate(
                                    scriptCandidates.get(0), scriptCandidates.get(0), null, null, null, null, true));
                            waitingForSecondTab[0] = false;
                            lastWord[0] = "";
                        } else {
                            // Multiple candidates: find LCP first
                            String lcp = scriptCandidates.get(0);
                            for (String candidate : scriptCandidates) {
                                while (!candidate.startsWith(lcp)) {
                                    lcp = lcp.substring(0, lcp.length() - 1);
                                }
                            }

                            if (lcp.length() > currentWord.length()) {
                                // LCP extends current input: complete to LCP, no bell
                                candidates.add(new Candidate(
                                        lcp, lcp, null, null, null, null, false));
                                waitingForSecondTab[0] = false;
                                lastWord[0] = "";
                            } else {
                                // LCP == current input: bell then list
                                if (waitingForSecondTab[0] && lastWord[0].equals(word)) {
                                    reader.getTerminal().writer().println();
                                    reader.getTerminal().writer().println(String.join("  ", scriptCandidates));
                                    reader.getTerminal().writer().flush();
                                    reader.callWidget(LineReader.REDRAW_LINE);
                                    reader.callWidget(LineReader.REDISPLAY);
                                    waitingForSecondTab[0] = false;
                                } else {
                                    reader.getTerminal().puts(org.jline.utils.InfoCmp.Capability.bell);
                                    reader.getTerminal().flush();
                                    waitingForSecondTab[0] = true;
                                    lastWord[0] = word;
                                }
                            }
                        }
                    } catch (Exception e) {
                        // fall through to normal completion
                    }
                    return;
                }
                File cwd = new File(System.getProperty("user.dir"));

                // Split word into directory part and prefix
                String dirPart;
                String prefix;

                int lastSlash = word.lastIndexOf('/');
                if (lastSlash >= 0) {
                    dirPart = word.substring(0, lastSlash + 1); // includes trailing /
                    prefix = word.substring(lastSlash + 1);
                } else {
                    dirPart = "";
                    prefix = word;
                }

                // Resolve the directory to search
                File searchDir;
                if (dirPart.isEmpty()) {
                    searchDir = cwd;
                } else if (dirPart.startsWith("/")) {
                    searchDir = new File(dirPart);
                } else {
                    searchDir = new File(cwd, dirPart);
                }

                File[] files = searchDir.listFiles();
                if (files == null)
                    return;

                List<String> matches = new ArrayList<>();
                for (File file : files) {
                    if (file.getName().startsWith(prefix)) {
                        matches.add(file.getName());
                    }
                }

                matches = matches.stream().sorted().toList();

                if (matches.isEmpty()) {
                    reader.getTerminal().puts(org.jline.utils.InfoCmp.Capability.bell);
                    reader.getTerminal().flush();
                } else if (matches.size() == 1) {
                    String matchedName = matches.get(0);
                    File matchedFile = new File(searchDir, matchedName);
                    String completed = dirPart + matchedName;

                    if (matchedFile.isDirectory()) {
                        // Directory: append / with no trailing space
                        candidates.add(new Candidate(
                                completed + "/", completed + "/", null, null, null, null, false));
                    } else {
                        // File: append trailing space
                        candidates.add(new Candidate(
                                completed, completed, null, null, null, null, true));
                    }
                } else {
                    // Multiple file/dir matches
                    List<String> displayMatches = matches.stream()
                            .map(m -> {
                                File f = new File(searchDir, m);
                                return f.isDirectory() ? m + "/" : m;
                            })
                            .sorted()
                            .toList();

                    // Find LCP (on raw names, without /)
                    String lcp = matches.get(0);
                    for (String match : matches) {
                        while (!match.startsWith(lcp)) {
                            lcp = lcp.substring(0, lcp.length() - 1);
                        }
                    }

                    String completed = dirPart + lcp;

                    if (completed.length() > word.length()) {
                        // Can complete further to LCP
                        candidates.add(new Candidate(
                                completed, completed, null, null, null, null, false));
                        waitingForSecondTab[0] = false;
                        lastWord[0] = "";
                    } else {
                        // LCP == current input: bell then list
                        if (waitingForSecondTab[0] && lastWord[0].equals(word)) {
                            reader.getTerminal().writer().println();
                            reader.getTerminal().writer().println(String.join("  ", displayMatches));
                            reader.getTerminal().writer().flush();
                            reader.callWidget(LineReader.REDRAW_LINE);
                            reader.callWidget(LineReader.REDISPLAY);
                            waitingForSecondTab[0] = false;
                        } else {
                            reader.getTerminal().puts(org.jline.utils.InfoCmp.Capability.bell);
                            reader.getTerminal().flush();
                            waitingForSecondTab[0] = true;
                            lastWord[0] = word;
                        }
                    }
                }
            }
        };

        Terminal terminal = TerminalBuilder.builder()
                .system(true)
                .build();

        LineReader reader = LineReaderBuilder.builder()
                .terminal(terminal)
                .completer(completer)
                .option(LineReader.Option.DISABLE_EVENT_EXPANSION, true)
                .option(LineReader.Option.AUTO_MENU, false)
                .option(LineReader.Option.AUTO_LIST, false)
                .option(LineReader.Option.LIST_AMBIGUOUS, false)
                .option(LineReader.Option.MENU_COMPLETE, false)
                .build();

        reader.setVariable(LineReader.BELL_STYLE, "audible");

        File currentDirectory = new File(System.getProperty("user.dir"));

        while (true) {

            reapJobs();
            String input = reader.readLine("$ ");

            if (input.isBlank()) {
                continue;
            }

            List<String> parsed = parseCommand(input);

            // Check for pipeline
            if (parsed.contains("|")) {
                List<List<String>> commands = new ArrayList<>();
                List<String> current = new ArrayList<>();

                for (String token : parsed) {
                    if (token.equals("|")) {
                        if (!current.isEmpty()) {
                            commands.add(new ArrayList<>(current));
                            current.clear();
                        }
                    } else {
                        current.add(token);
                    }
                }
                if (!current.isEmpty()) {
                    commands.add(current);
                }

                executePipeline(commands, currentDirectory);
                continue; // skip normal command handling
            }

            String outputFile = null;
            String errorFile = null;

            boolean appendOutput = false;
            boolean appendError = false;

            for (int i = 0; i < parsed.size(); i++) {
                String token = parsed.get(i);

                if (token.equals(">") || token.equals("1>")) {
                    outputFile = parsed.get(i + 1);
                    appendOutput = false;
                    parsed = new ArrayList<>(parsed.subList(0, i));
                    break;
                }

                if (token.equals(">>") || token.equals("1>>")) {
                    outputFile = parsed.get(i + 1);
                    appendOutput = true;
                    parsed = new ArrayList<>(parsed.subList(0, i));
                    break;
                }

                if (token.equals("2>")) {
                    errorFile = parsed.get(i + 1);
                    appendError = false;
                    parsed = new ArrayList<>(parsed.subList(0, i));
                    break;
                }

                if (token.equals("2>>")) {
                    errorFile = parsed.get(i + 1);
                    appendError = true;
                    parsed = new ArrayList<>(parsed.subList(0, i));
                    break;
                }
            }

            if (parsed.isEmpty()) {
                continue;
            }

            // Check for background execution
            boolean runInBackground = false;
            if (!parsed.isEmpty() && parsed.get(parsed.size() - 1).equals("&")) {
                runInBackground = true;
                parsed = new ArrayList<>(parsed.subList(0, parsed.size() - 1));
            }

            if (parsed.isEmpty()) {
                continue;
            }

            String command = parsed.get(0);

            switch (command) {

                case "echo":
                    String echoOutput = String.join(" ", parsed.subList(1, parsed.size()));

                    if (outputFile != null) {
                        try (PrintWriter writer = new PrintWriter(new FileWriter(outputFile, appendOutput))) {

                            writer.println(echoOutput);

                        } catch (IOException e) {
                            e.printStackTrace();
                        }
                    } else {
                        System.out.println(echoOutput);
                    }

                    if (errorFile != null) {
                        try (PrintWriter ignored = new PrintWriter(
                                new FileWriter(errorFile, appendError))) {
                        } catch (IOException e) {
                            e.printStackTrace();
                        }
                    }

                    break;

                case "type":
                    if (parsed.size() > 1) {
                        String target = parsed.get(1);

                        if (BUILTINS.contains(target)) {
                            System.out.println(target + " is a shell builtin");
                        } else {
                            File executable = findExecutable(target);

                            if (executable != null) {
                                System.out.println(target + " is " + executable.getAbsolutePath());
                            } else {
                                System.out.println(target + ": not found");
                            }
                        }
                    }
                    break;

                case "exit":
                    return;

                case "pwd":
                    System.out.println(currentDirectory.getAbsolutePath());
                    break;

                case "cd":
                    if (parsed.size() > 1) {
                        try {
                            File target;

                            if (parsed.get(1).equals("~")) {
                                target = new File(System.getenv("HOME"));
                            } else if (new File(parsed.get(1)).isAbsolute()) {
                                target = new File(parsed.get(1));
                            } else {
                                target = new File(currentDirectory, parsed.get(1));
                            }

                            target = target.getCanonicalFile();

                            if (target.exists() && target.isDirectory()) {
                                currentDirectory = target;
                            } else {
                                System.out.println(
                                        "cd: " + parsed.get(1) + ": No such file or directory");
                            }
                        } catch (IOException e) {
                            System.out.println(
                                    "cd: " + parsed.get(1) + ": No such file or directory");
                        }
                    }
                    break;

                case "complete":
                    if (parsed.size() >= 2 && parsed.get(1).equals("-p")) {
                        if (parsed.size() >= 3) {
                            String targetCmd = parsed.get(2);
                            String spec = completionSpecs.get(targetCmd);
                            if (spec != null) {
                                System.out.println("complete -C '" + spec + "' " + targetCmd);
                            } else {
                                System.out.println("complete: " + targetCmd + ": no completion specification");
                            }
                        }
                    } else if (parsed.size() >= 3 && parsed.get(1).equals("-r")) {
                        String targetCmd = parsed.get(2);
                        completionSpecs.remove(targetCmd); // no-op if not present
                    } else if (parsed.size() >= 4 && parsed.get(1).equals("-C")) {
                        String scriptPath = parsed.get(2);
                        String targetCmd = parsed.get(3);
                        completionSpecs.put(targetCmd, scriptPath);
                    }
                    break;

                case "jobs":
                    List<JobRecord> jobsDone = new ArrayList<>();
                    List<JobRecord> allJobs = new ArrayList<>(jobs); // snapshot

                    for (int j = 0; j < allJobs.size(); j++) {
                        JobRecord job = allJobs.get(j);
                        boolean done = !job.process().isAlive();

                        // Marker based on position in REMAINING running jobs after done removed
                        // But tester wants order by job number with markers on running jobs
                        String marker;
                        if (j == allJobs.size() - 1)
                            marker = "+";
                        else if (j == allJobs.size() - 2)
                            marker = "-";
                        else
                            marker = " ";

                        if (done) {
                            String cmdNoAmp = job.commandStr().replaceAll(" &$", "");
                            System.out.println("[" + job.jobNumber() + "]" + marker + "  " +
                                    String.format("%-24s", "Done") + cmdNoAmp);
                            jobsDone.add(job);
                        } else {
                            System.out.println("[" + job.jobNumber() + "]" + marker + "  " +
                                    String.format("%-24s", "Running") + job.commandStr());
                        }
                    }
                    jobs.removeAll(jobsDone);
                    break;

                default:
                    File executable = findExecutable(command);

                    if (executable != null) {
                        try {
                            ProcessBuilder pb = new ProcessBuilder(parsed);
                            pb.directory(currentDirectory);

                            if (outputFile != null) {
                                if (appendOutput) {
                                    pb.redirectOutput(ProcessBuilder.Redirect.appendTo(new File(outputFile)));
                                } else {
                                    pb.redirectOutput(ProcessBuilder.Redirect.to(new File(outputFile)));
                                }
                            } else {
                                pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                            }

                            if (errorFile != null) {
                                if (appendError) {
                                    pb.redirectError(ProcessBuilder.Redirect.appendTo(new File(errorFile)));
                                } else {
                                    pb.redirectError(ProcessBuilder.Redirect.to(new File(errorFile)));
                                }
                            } else {
                                pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                            }

                            pb.redirectInput(ProcessBuilder.Redirect.INHERIT); // add this line
                            Process process = pb.start();

                            if (runInBackground) {
                                // Calculate next job number: 1 if table empty, else max+1
                                int jobNumber = jobs.isEmpty() ? 1
                                        : jobs.stream().mapToInt(JobRecord::jobNumber).max().getAsInt() + 1;
                                long pid = process.pid();
                                String commandStr = String.join(" ", parsed) + " &";
                                jobs.add(new JobRecord(jobNumber, pid, commandStr, process));
                                System.out.println("[" + jobNumber + "] " + pid);
                            } else {
                                process.waitFor();
                            }
                        } catch (Exception e) {
                            e.printStackTrace();
                        }
                    } else {
                        System.out.println(command + ": command not found");
                    }
            }
        }
    }

    private static File findExecutable(String command) {
        String pathEnv = System.getenv("PATH");

        if (pathEnv == null) {
            return null;
        }

        for (String dir : pathEnv.split(File.pathSeparator)) {
            File file = new File(dir, command);

            if (file.exists() && file.isFile() && file.canExecute()) {
                return file;
            }
        }

        return null;
    }

    private static List<String> parseCommand(String input) {
        List<String> args = new ArrayList<>();
        StringBuilder current = new StringBuilder();

        boolean inSingleQuotes = false;
        boolean inDoubleQuotes = false;

        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);

            if (c == '\\') {
                if (inSingleQuotes) {
                    current.append('\\');
                    continue;
                }

                if (i + 1 < input.length()) {
                    char next = input.charAt(i + 1);

                    if (inDoubleQuotes) {
                        if (next == '"' || next == '\\' || next == '$' || next == '`') {
                            current.append(next);
                            i++;
                        } else {
                            current.append('\\');
                        }
                        continue;
                    }

                    // Outside quotes: backslash escapes next char always
                    current.append(next);
                    i++;
                    continue;
                }

                current.append('\\');
                continue;
            }

            if (c == '\'' && !inDoubleQuotes) {
                inSingleQuotes = !inSingleQuotes;
                continue;
            }

            if (c == '"' && !inSingleQuotes) {
                inDoubleQuotes = !inDoubleQuotes;
                continue;
            }

            if (Character.isWhitespace(c) && !inSingleQuotes && !inDoubleQuotes) {
                if (current.length() > 0) {
                    args.add(current.toString());
                    current.setLength(0);
                }
                continue;
            }

            current.append(c);
        }

        if (current.length() > 0) {
            args.add(current.toString());
        }

        return args;
    }

    private static List<String> getMatchingExecutables(String prefix) {
        List<String> matches = new ArrayList<>();

        String pathEnv = System.getenv("PATH");

        if (pathEnv == null) {
            return matches;
        }

        for (String dir : pathEnv.split(File.pathSeparator)) {
            File directory = new File(dir);

            if (!directory.exists() || !directory.isDirectory()) {
                continue;
            }

            File[] files = directory.listFiles();

            if (files == null) {
                continue;
            }

            for (File file : files) {
                if (file.isFile()
                        && file.canExecute()
                        && file.getName().startsWith(prefix)) {

                    matches.add(file.getName());
                }
            }
        }

        return matches.stream()
                .distinct()
                .sorted()
                .toList();
    }

    private static void reapJobs() {
        List<JobRecord> toRemove = new ArrayList<>();

        for (int j = 0; j < jobs.size(); j++) {
            JobRecord job = jobs.get(j);
            if (!job.process().isAlive()) {
                String marker;
                if (j == jobs.size() - 1)
                    marker = "+";
                else if (j == jobs.size() - 2)
                    marker = "-";
                else
                    marker = " ";

                String cmdNoAmp = job.commandStr().replaceAll(" &$", "");
                System.out.println("[" + job.jobNumber() + "]" + marker + "  " +
                        String.format("%-24s", "Done") + cmdNoAmp);
                toRemove.add(job);
            }
        }

        jobs.removeAll(toRemove);
    }

    private static void executePipeline(List<List<String>> commands, File currentDirectory) throws Exception {
        int n = commands.size();
        List<ProcessBuilder> externalBuilders = new ArrayList<>();

        // Check if any command is a builtin
        boolean hasBuiltin = commands.stream().anyMatch(cmd -> !cmd.isEmpty() && BUILTINS.contains(cmd.get(0)));

        if (!hasBuiltin) {
            // All external: use startPipeline
            List<ProcessBuilder> builders = new ArrayList<>();
            for (List<String> cmd : commands) {
                ProcessBuilder pb = new ProcessBuilder(cmd);
                pb.directory(currentDirectory);
                builders.add(pb);
            }
            builders.get(0).redirectInput(ProcessBuilder.Redirect.INHERIT);
            builders.get(builders.size() - 1).redirectOutput(ProcessBuilder.Redirect.INHERIT);
            builders.get(builders.size() - 1).redirectError(ProcessBuilder.Redirect.INHERIT);
            List<Process> processes = ProcessBuilder.startPipeline(builders);
            for (Process p : processes)
                p.waitFor();
            return;
        }

        // Has builtins: run each command in a thread/process with piped streams
        java.io.InputStream[] pipeIn = new java.io.InputStream[n];
        java.io.OutputStream[] pipeOut = new java.io.OutputStream[n];

        // Create pipes between stages
        java.io.PipedOutputStream[] pipedOuts = new java.io.PipedOutputStream[n - 1];
        java.io.PipedInputStream[] pipedIns = new java.io.PipedInputStream[n - 1];
        for (int i = 0; i < n - 1; i++) {
            pipedOuts[i] = new java.io.PipedOutputStream();
            pipedIns[i] = new java.io.PipedInputStream(pipedOuts[i], 65536);
        }

        List<Thread> threads = new ArrayList<>();
        List<Process> processes = new ArrayList<>();

        for (int i = 0; i < n; i++) {
            List<String> cmd = commands.get(i);
            String cmdName = cmd.get(0);

            final java.io.InputStream stdinStream = (i == 0) ? System.in : pipedIns[i - 1];
            final java.io.OutputStream stdoutStream = (i == n - 1) ? System.out : pipedOuts[i];

            if (BUILTINS.contains(cmdName)) {
                Thread t = new Thread(() -> {
                    try {
                        java.io.PrintStream out = (stdoutStream == System.out)
                                ? System.out
                                : new java.io.PrintStream(stdoutStream);
                        java.io.BufferedReader in = new java.io.BufferedReader(
                                new java.io.InputStreamReader(stdinStream));

                        executeBuiltinInPipeline(cmd, in, out, currentDirectory);

                        if (stdoutStream != System.out)
                            stdoutStream.close();
                    } catch (Exception e) {
                        // ignore
                    }
                });
                t.start();
                threads.add(t);
            } else {
                ProcessBuilder pb = new ProcessBuilder(cmd);
                pb.directory(currentDirectory);
                pb.redirectError(ProcessBuilder.Redirect.INHERIT);

                // For first command with no builtin before it, inherit stdin
                if (i == 0) {
                    pb.redirectInput(ProcessBuilder.Redirect.INHERIT);
                }
                // For last command, inherit stdout
                if (i == n - 1) {
                    pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                }

                Process p = pb.start();
                processes.add(p);

                // Feed stdin from pipe to process (not first command)
                if (i > 0) {
                    final java.io.InputStream src = stdinStream;
                    final Process proc = p;
                    Thread feeder = new Thread(() -> {
                        try {
                            src.transferTo(proc.getOutputStream());
                        } catch (IOException e) {
                            // ignore
                        } finally {
                            try {
                                proc.getOutputStream().close();
                            } catch (IOException e) {
                            }
                        }
                    });
                    feeder.setDaemon(true);
                    feeder.start();
                }

                // Drain stdout to next pipe (not last command)
                if (i < n - 1) {
                    final java.io.OutputStream dst = stdoutStream;
                    final Process proc = p;
                    Thread drainer = new Thread(() -> {
                        try {
                            proc.getInputStream().transferTo(dst);
                            dst.close();
                        } catch (IOException e) {
                            // ignore
                        }
                    });
                    drainer.setDaemon(true);
                    drainer.start();
                }
            }
        }

        for (Thread t : threads)
            t.join();
        for (Process p : processes)
            p.waitFor();
    }

    private static void executeBuiltinInPipeline(List<String> cmd, java.io.BufferedReader in,
            java.io.PrintStream out, File currentDirectory) {
        String name = cmd.get(0);
        switch (name) {
            case "echo":
                out.println(String.join(" ", cmd.subList(1, cmd.size())));
                break;
            case "type":
                if (cmd.size() > 1) {
                    String target = cmd.get(1);
                    if (BUILTINS.contains(target)) {
                        out.println(target + " is a shell builtin");
                    } else {
                        File exec = findExecutable(target);
                        if (exec != null)
                            out.println(target + " is " + exec.getAbsolutePath());
                        else
                            out.println(target + ": not found");
                    }
                }
                break;
            case "pwd":
                out.println(currentDirectory.getAbsolutePath());
                break;
        }
    }
}