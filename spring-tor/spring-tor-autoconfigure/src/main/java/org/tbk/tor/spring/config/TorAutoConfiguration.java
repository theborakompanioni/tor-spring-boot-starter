package org.tbk.tor.spring.config;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import lombok.extern.slf4j.Slf4j;
import org.berndpruenster.netlayer.tor.NativeTor;
import org.berndpruenster.netlayer.tor.Tor;
import org.berndpruenster.netlayer.tor.Torrc;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.tbk.tor.NativeTorFactory;
import org.tbk.tor.NetlayerTorClient;
import org.tbk.tor.TorClient;
import org.tbk.tor.TorFactory;
import org.tbk.tor.hs.DefaultTorHiddenServiceSocketFactory;
import org.tbk.tor.hs.HiddenServiceDefinition;
import org.tbk.tor.hs.TorHiddenServiceSocketFactory;

import java.io.File;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;

import static java.util.Objects.requireNonNull;

@Slf4j
@AutoConfiguration
@EnableConfigurationProperties(TorAutoConfigProperties.class)
@ConditionalOnProperty(value = "org.tbk.tor.enabled", havingValue = "true", matchIfMissing = true)
public class TorAutoConfiguration {

    private final TorAutoConfigProperties properties;

    public TorAutoConfiguration(TorAutoConfigProperties properties) {
        this.properties = requireNonNull(properties);
    }

    @Bean
    @ConditionalOnBean(HiddenServiceDefinition.class)
    @ConditionalOnMissingBean
    public Torrc torrcWithHiddenServiceDefinitions(List<HiddenServiceDefinition> hiddenServices) throws IOException {
        LinkedHashMap<String, String> torrcEntries = new LinkedHashMap<>();

        // torrc entries are stored in a map, hence only the last hidden service definition takes effect.
        // multiple hidden services are not supported till netlayer supports it (see netlayer#13).
        hiddenServices.forEach(it -> {
            String hiddenServicePort = String.format("%d %s:%d", it.getVirtualPort(), it.getHost(), it.getPort());

            torrcEntries.put("HiddenServiceDir", it.getDirectory().getAbsolutePath());
            torrcEntries.put("HiddenServicePort", hiddenServicePort);
        });

        return new Torrc(torrcEntries);
    }

    @Bean
    @ConditionalOnMissingBean
    public Torrc torrc() throws IOException {
        return new Torrc(new LinkedHashMap<>());
    }

    @Bean
    @ConditionalOnMissingBean(Tor.class)
    @SuppressFBWarnings("PATH_TRAVERSAL_IN")
    public TorFactory<NativeTor> nativeTorFactory(Torrc torrc) {
        File workingDirectory = new File(properties.getWorkingDirectory());
        return new NativeTorFactory(workingDirectory, torrc);
    }

    @Bean(destroyMethod = "shutdown")
    @ConditionalOnMissingBean(Tor.class)
    public NativeTor nativeTor(TorFactory<NativeTor> nativeTorFactory) {
        NativeTor tor = nativeTorFactory.create()
                .blockOptional(properties.getStartupTimeout())
                .orElseThrow(() -> new IllegalStateException("Could not start tor"));

        if (Tor.getDefault() == null) {
            // set default instance, so it can be omitted whenever creating Tor (Server)Sockets
            Tor.setDefault(tor);
        }

        return tor;
    }

    @Bean
    @ConditionalOnMissingBean
    public TorClient torClient(Tor tor) {
        return new NetlayerTorClient(tor);
    }

    @Bean
    @ConditionalOnMissingBean
    public TorHiddenServiceSocketFactory torHiddenServiceSocketFactory(Tor tor) {
        return new DefaultTorHiddenServiceSocketFactory(tor);
    }
}
