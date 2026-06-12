import java.io.File;
import java.util.Scanner;
import java.util.Set;

public class Main {
    public static void main(String[] args) {
        Scanner scanner = new Scanner(System.in);

        Set<String> builtins = Set.of("echo", "exit", "type");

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
                            String pathEnv = System.getenv("PATH");
                            String[] directories = pathEnv.split(File.pathSeparator);

                            boolean found = false;

                            for (String dir : directories) {
                                File file = new File(dir, target);

                                if (file.exists() && file.isFile() && file.canExecute()) {
                                    System.out.println(target + " is " + file.getAbsolutePath());
                                    found = true;
                                    break;
                                }
                            }

                            if (!found) {
                                System.out.println(target + ": not found");
                            }
                        }
                    }
                    break;

                case "exit":
                    return;

                default:
                    System.out.println(command + ": command not found");
            }
        }
    }
}