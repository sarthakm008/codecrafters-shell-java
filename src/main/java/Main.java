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
                            System.out.println(target + ": not found");
                        }
                    }
                    break;

                case "exit":
                    if (parts.length > 1 && parts[1].equals("0")) {
                        return;
                    }
                    break;

                default:
                    System.out.println(command + ": command not found");
            }
        }
    }
}