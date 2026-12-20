package com.shieldpay.fraud.simulation;

import com.shieldpay.fraud.common.v1.EnrichedTransaction;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Reads the files written by data/generate_dataset.py. */
public final class DatasetFile {

    private DatasetFile() {}

    public static List<LabelledTransaction> read(Path directory) {
        List<LabelledTransaction> result = new ArrayList<>();
        try (InputStream data = new BufferedInputStream(Files.newInputStream(directory.resolve("transactions.bin"))); var labels = Files.newBufferedReader(directory.resolve("labels.csv"))) {
            labels.readLine();
            for (String line = labels.readLine(); line != null; line = labels.readLine()) {
                String[] c = line.split(",", -1);
                EnrichedTransaction tx = EnrichedTransaction.parseDelimitedFrom(data);
                if (tx == null || !tx.getCore().getTransactionId().equals(c[0])) {
                    throw new IllegalArgumentException("transactions and labels differ at " + c[0]);
                }
                result.add(new LabelledTransaction(tx, c[1].equals("1"), c[2],
                        Map.of("is_new_country", Boolean.valueOf(c[3]), "is_new_mcc", Boolean.valueOf(c[4]), "ecom_share_90d", Double.valueOf(c[5]))));
            }
            return result;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
