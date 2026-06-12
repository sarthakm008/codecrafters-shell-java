import java.util.Scanner;

public class Main {
    public static void main(String[] args) throws Exception {
        // TODO: Uncomment the code below to pass the first stage
        Scanner sc = new Scanner(System.in);

        System.out.print("$ ");
        String command = sc.nextLine();

        System.out.printlm(command + ": command not found");
    }
}
