package com.shieldpay.fraud.ml.onnx;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtLoggingLevel;
import ai.onnxruntime.OrtSession;
import com.shieldpay.fraud.ml.ModelRunner;
import java.nio.FloatBuffer;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

/** ONNX Runtime inside the Java process (ADR-013). One session serves all threads. */
public final class OnnxRunner implements ModelRunner {

    // ONNX Runtime writes its own log lines, in its own format, outside the JSON standard (logging.yaml). Only its errors pass:
    // on a cloud machine its device search warns about every display adapter that is not on PCI (seen on GitHub's Linux runners).
    private final OrtEnvironment environment = OrtEnvironment.getEnvironment(OrtLoggingLevel.ORT_LOGGING_LEVEL_ERROR, "onnxruntime");
    private final OrtSession supervised;
    private final OrtSession unsupervised;

    public OnnxRunner(Path directory) {
        try (OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
            // One transaction is a small job. More threads would only wait for each other, and take CPU from other requests.
            options.setIntraOpNumThreads(1);
            options.setInterOpNumThreads(1);
            this.supervised = environment.createSession(directory.resolve("supervised.onnx").toString(), options);
            this.unsupervised = environment.createSession(directory.resolve("unsupervised.onnx").toString(), options);
        } catch (OrtException e) {
            throw new IllegalStateException("cannot load the models in " + directory, e);
        }
    }

    @Override
    public Raw run(float[] input) {
        try (OnnxTensor tensor = OnnxTensor.createTensor(environment, FloatBuffer.wrap(input), new long[] {1, input.length})) {
            double p = Math.clamp(output(supervised, "probabilities", tensor)[1], 1e-7, 1 - 1e-7);
            // The decision function is lower for stranger transactions.
            return new Raw(Math.log(p / (1 - p)), -output(unsupervised, "scores", tensor)[0]);
        } catch (OrtException e) {
            throw new IllegalStateException("inference failed", e);
        }
    }

    private static float[] output(OrtSession session, String name, OnnxTensor input) throws OrtException {
        try (OrtSession.Result result = session.run(Map.of(session.getInputNames().iterator().next(), input), Set.of(name))) {
            return ((float[][]) result.get(0).getValue())[0];
        }
    }

    @Override
    public void close() {
        try {
            supervised.close();
            unsupervised.close();
        } catch (OrtException e) {
            throw new IllegalStateException(e);
        }
    }
}
