package com.shieldpay.fraud.ml;

/** Runs the models of one package. The only thing an inference engine has to implement. */
public interface ModelRunner extends AutoCloseable {

    /** {@code supervised} in log-odds, {@code unsupervised} higher for stranger transactions. */
    record Raw(double supervised, double unsupervised) {}

    Raw run(float[] input);

    @Override
    void close();
}
