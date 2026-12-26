package moe.vitamin.minecraft.mcp.smoke;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

final class FakeServerProcess {

    private FakeServerProcess() {
    }

    public static void main(String[] args) throws IOException {
        System.out.println("[INFO]: Done (1.0s)! For help, type \"help\"");
        BufferedReader input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        long time = 0;
        int blockTests = 0;
        for (String line = input.readLine(); line != null; line = input.readLine()) {
            if (line.equals("stop")) {
                System.out.println("Stopping the server");
                return;
            }
            if (line.startsWith("data get storage ")) {
                System.out.println("Storage " + line.substring(17) + " has the following contents: {}");
            } else if (line.equals("data get entity Mover Pos")) {
                System.out.println("Mover has the following entity data: [-5.5d, 204.0d, 4.5d]");
            } else if (line.equals("time query gametime")) {
                time++;
                System.out.println("The time is " + time);
            } else if (line.startsWith("execute if block")) {
                System.out.println(++blockTests < 3 ? "Test failed" : "Test passed");
            } else if (line.startsWith("execute if")) {
                System.out.println("Test passed, count: 1");
            } else if (line.equals("title @a title {}")) {
                System.out.println("No player was found");
            } else {
                System.out.println("ran " + line);
            }
        }
    }
}
