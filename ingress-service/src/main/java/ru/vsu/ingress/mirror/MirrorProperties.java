package ru.vsu.ingress.mirror;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "mirror")
public class MirrorProperties {
    private double ratio = 1.0; // По умолчанию 100%

    public double getRatio() {
        return ratio;
    }

    public void setRatio(double ratio) {
        this.ratio = ratio;
    }
}