package com.prince.codereview.review;

import java.io.IOException;

public final class SemgrepFakeCli {

    private SemgrepFakeCli() {
    }

    public static void main(String[] args) throws InterruptedException, IOException {
        if (args.length > 0 && args[0].equals("sleep")) {
            Thread.sleep(5_000);
            return;
        }
        if (args.length > 0 && args[0].equals("large-output")) {
            System.out.write(new byte[6 * 1024 * 1024]);
            return;
        }
        System.out.print("{\"results\":[],\"errors\":[]}");
    }
}
