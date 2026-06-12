import java.util.Scanner;
import java.util.Set;

public class Main {
    public static void main(String[] args) {
        Scanner scanner = new Scanner(System.in);

        Set<String> builtins = Set.of("echo", "exit", "type");

        while (true) {
            System.out.print("$ ");

            String input = scanner.nextLine();
            String[] parts = input.split("\\s+");

            if (parts[0].equals("echo")) {
                if (parts.length > 1) {
                    System.out.println(input.substring(5));
                } else {
                    System.out.println();
                }
            } else if (parts[0].equals("type")) {
                if (parts.length > 1) {
                    String command = parts[1];

                    if (builtins.contains(command)) {
                        System.out.println(command + " is a shell builtin");
                    } else {
                        System.out.println(command + ": not found");
                    }
                }
            } else {
                System.out.println(parts[0] + ": command not found");
            }
        }
    }
}