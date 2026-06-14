import java.io.File;
import java.util.Scanner;
import java.util.Set;
import java.io.IOException;

public class Main {
    public static void main(String[] args) {
        Scanner scanner = new Scanner(System.in);
        File currentDirectory = new File(System.getProperty("user.dir"));
        Set<String> builtins = Set.of("echo", "exit", "type", "pwd", "cd");

        while (true) {
            System.out.print("$ ");

            String input = scanner.nextLine();

            if (input.isBlank()) {
                continue;
            }

            String[] parts = input.split(" ");
            String command = parts[0];

            switch (command) {

                case "echo":
                    if (input.length() > 5) {
                        System.out.println(input.substring(5));
                    } else {
                        System.out.println();
                    }
                    break;

                case "type":
                    if (parts.length > 1) {
                        String target = parts[1];

                        if (builtins.contains(target)) {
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
                    if (parts.length > 1) {
                        try {
                            File target;

                            if (parts[1].equals("~")) {
                                target = new File(System.getenv("HOME"));
                            } else if (new File(parts[1]).isAbsolute()) {
                                target = new File(parts[1]);
                            } else {
                                target = new File(currentDirectory, parts[1]);
                            }

                            target = target.getCanonicalFile();

                            if (target.exists() && target.isDirectory()) {
                                currentDirectory = target;
                            } else {
                                System.out.println(
                                        "cd: " + parts[1] + ": No such file or directory");
                            }
                        } catch (IOException e) {
                            System.out.println(
                                    "cd: " + parts[1] + ": No such file or directory");
                        }
                    }
                    break;

                default:
                    File executable = findExecutable(command);

                    if (executable != null) {
                        try {
                            ProcessBuilder pb = new ProcessBuilder(parts);
                            pb.directory(currentDirectory);
                            pb.inheritIO();

                            Process process = pb.start();
                            process.waitFor();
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
}