package com.admin.service.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.Config;
import org.apache.kafka.clients.admin.ConfigEntry;
import org.apache.kafka.clients.admin.ConsumerGroupListing;
import org.apache.kafka.clients.admin.CreatePartitionsResult;
import org.apache.kafka.clients.admin.CreateTopicsResult;
import org.apache.kafka.clients.admin.DeleteConsumerGroupsResult;
import org.apache.kafka.clients.admin.DeleteTopicsResult;
import org.apache.kafka.clients.admin.DescribeClusterResult;
import org.apache.kafka.clients.admin.DescribeConfigsResult;
import org.apache.kafka.clients.admin.DescribeTopicsResult;
import org.apache.kafka.clients.admin.AlterConfigsResult;
import org.apache.kafka.clients.admin.ListConsumerGroupOffsetsResult;
import org.apache.kafka.clients.admin.ListConsumerGroupsResult;
import org.apache.kafka.clients.admin.ListOffsetsResult;
import org.apache.kafka.clients.admin.ListOffsetsResult.ListOffsetsResultInfo;
import org.apache.kafka.clients.admin.ListTopicsResult;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.KafkaFuture;
import org.apache.kafka.common.Node;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.config.ConfigResource;
import org.apache.kafka.common.errors.GroupIdNotFoundException;
import org.apache.kafka.common.errors.GroupNotEmptyException;
import org.apache.kafka.common.errors.InvalidPartitionsException;
import org.apache.kafka.common.errors.TimeoutException;
import org.apache.kafka.common.errors.TopicExistsException;
import org.apache.kafka.common.errors.UnknownTopicOrPartitionException;
import org.apache.kafka.common.internals.KafkaFutureImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.admin.service.exception.RecursoNoEncontradoException;
import com.admin.service.exception.RecursoYaExisteException;

@ExtendWith(MockitoExtension.class)
class KafkaAdminServiceTest {

    @Mock
    private AdminClient adminClient;

    private KafkaAdminService service;

    @BeforeEach
    void setUp() {
        service = new KafkaAdminService(adminClient);
    }

    // ------------------------------------------------------------ helpers

    private static <T> KafkaFuture<T> fallido(Throwable causa) {
        KafkaFutureImpl<T> f = new KafkaFutureImpl<>();
        f.completeExceptionally(causa);
        return f;
    }

    private static KafkaFuture<Void> ok() {
        return KafkaFuture.completedFuture(null);
    }

    // ------------------------------------------------------------ tópicos

    @Test
    void crearTopicoLlamaAlAdminClientConElNombre() {
        CreateTopicsResult result = mock(CreateTopicsResult.class);
        when(result.all()).thenReturn(ok());
        when(adminClient.createTopics(anyCollection())).thenReturn(result);

        service.createTopic("pedidos", 3, (short) 3, Map.of("retention.ms", "60000"));

        verify(adminClient).createTopics(argThat((Collection<NewTopic> c) -> {
            NewTopic t = c.iterator().next();
            return t.name().equals("pedidos") && "60000".equals(t.configs().get("retention.ms"));
        }));
    }

    @Test
    void crearTopicoExistenteDaYaExiste() {
        CreateTopicsResult result = mock(CreateTopicsResult.class);
        when(result.all()).thenReturn(fallido(new TopicExistsException("ya existe")));
        when(adminClient.createTopics(anyCollection())).thenReturn(result);

        assertThrows(RecursoYaExisteException.class,
                () -> service.createTopic("pedidos", 3, (short) 3, null));
    }

    @Test
    void crearTopicoConErrorGenericoLanzaRuntimeConMensaje() {
        CreateTopicsResult result = mock(CreateTopicsResult.class);
        when(result.all()).thenReturn(fallido(new TimeoutException("sin respuesta")));
        when(adminClient.createTopics(anyCollection())).thenReturn(result);

        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> service.createTopic("pedidos", 3, (short) 3, null));

        assertTrue(ex.getMessage().startsWith("Error al crear tópico Kafka"));
    }

    @Test
    void listarTopicosDevuelveLosNombres() {
        ListTopicsResult result = mock(ListTopicsResult.class);
        when(result.names()).thenReturn(KafkaFuture.completedFuture(Set.of("a", "b")));
        when(adminClient.listTopics()).thenReturn(result);

        assertEquals(Set.of("a", "b"), service.listTopics());
    }

    @Test
    void describirTopicoDevuelveNombreParticionesYConfigs() {
        TopicDescription desc = new TopicDescription("pedidos", false, List.of());
        DescribeTopicsResult topicsResult = mock(DescribeTopicsResult.class);
        when(topicsResult.allTopicNames()).thenReturn(KafkaFuture.completedFuture(Map.of("pedidos", desc)));
        when(adminClient.describeTopics(anyCollection())).thenReturn(topicsResult);

        ConfigResource recurso = new ConfigResource(ConfigResource.Type.TOPIC, "pedidos");
        Config config = new Config(List.of(new ConfigEntry("retention.ms", "60000")));
        DescribeConfigsResult configsResult = mock(DescribeConfigsResult.class);
        when(configsResult.all()).thenReturn(KafkaFuture.completedFuture(Map.of(recurso, config)));
        when(adminClient.describeConfigs(anyCollection())).thenReturn(configsResult);

        Map<String, Object> info = service.describeTopic("pedidos");

        assertEquals("pedidos", info.get("name"));
        assertEquals(0, info.get("partitions"));
        @SuppressWarnings("unchecked")
        Map<String, String> configs = (Map<String, String>) info.get("configs");
        assertEquals("60000", configs.get("retention.ms"));
    }

    @Test
    void describirTopicoInexistenteDaNoEncontrado() {
        DescribeTopicsResult result = mock(DescribeTopicsResult.class);
        when(result.allTopicNames()).thenReturn(fallido(new UnknownTopicOrPartitionException("no existe")));
        when(adminClient.describeTopics(anyCollection())).thenReturn(result);

        assertThrows(RecursoNoEncontradoException.class, () -> service.describeTopic("fantasma"));
    }

    @Test
    void describirTopicoAusenteEnLaRespuestaDaNoEncontrado() {
        DescribeTopicsResult result = mock(DescribeTopicsResult.class);
        when(result.allTopicNames()).thenReturn(KafkaFuture.completedFuture(Map.of()));
        when(adminClient.describeTopics(anyCollection())).thenReturn(result);

        assertThrows(RecursoNoEncontradoException.class, () -> service.describeTopic("fantasma"));
    }

    @Test
    void actualizarConfigDeTopicoExistenteNoFalla() {
        AlterConfigsResult result = mock(AlterConfigsResult.class);
        when(result.all()).thenReturn(ok());
        when(adminClient.incrementalAlterConfigs(anyMap())).thenReturn(result);

        service.updateTopicConfig("pedidos", Map.of("cleanup.policy", "compact"));

        verify(adminClient).incrementalAlterConfigs(anyMap());
    }

    @Test
    void actualizarConfigDeTopicoInexistenteDaNoEncontrado() {
        AlterConfigsResult result = mock(AlterConfigsResult.class);
        when(result.all()).thenReturn(fallido(new UnknownTopicOrPartitionException("no existe")));
        when(adminClient.incrementalAlterConfigs(anyMap())).thenReturn(result);

        assertThrows(RecursoNoEncontradoException.class,
                () -> service.updateTopicConfig("fantasma", Map.of("cleanup.policy", "compact")));
    }

    @Test
    void aumentarParticionesNoFalla() {
        CreatePartitionsResult result = mock(CreatePartitionsResult.class);
        when(result.all()).thenReturn(ok());
        when(adminClient.createPartitions(anyMap())).thenReturn(result);

        service.increasePartitions("pedidos", 6);

        verify(adminClient).createPartitions(anyMap());
    }

    @Test
    void aumentarParticionesConTotalMenorDaIllegalArgument() {
        CreatePartitionsResult result = mock(CreatePartitionsResult.class);
        when(result.all()).thenReturn(fallido(new InvalidPartitionsException("menor al actual")));
        when(adminClient.createPartitions(anyMap())).thenReturn(result);

        assertThrows(IllegalArgumentException.class, () -> service.increasePartitions("pedidos", 1));
    }

    @Test
    void aumentarParticionesDeTopicoInexistenteDaNoEncontrado() {
        CreatePartitionsResult result = mock(CreatePartitionsResult.class);
        when(result.all()).thenReturn(fallido(new UnknownTopicOrPartitionException("no existe")));
        when(adminClient.createPartitions(anyMap())).thenReturn(result);

        assertThrows(RecursoNoEncontradoException.class, () -> service.increasePartitions("fantasma", 6));
    }

    @Test
    void eliminarTopicoExistenteNoFalla() {
        DeleteTopicsResult result = mock(DeleteTopicsResult.class);
        when(result.all()).thenReturn(ok());
        when(adminClient.deleteTopics(anyCollection())).thenReturn(result);

        service.deleteTopic("pedidos");

        verify(adminClient).deleteTopics(anyCollection());
    }

    @Test
    void eliminarTopicoInexistenteDaNoEncontrado() {
        DeleteTopicsResult result = mock(DeleteTopicsResult.class);
        when(result.all()).thenReturn(fallido(new UnknownTopicOrPartitionException("no existe")));
        when(adminClient.deleteTopics(anyCollection())).thenReturn(result);

        assertThrows(RecursoNoEncontradoException.class, () -> service.deleteTopic("fantasma"));
    }

    // ------------------------------------------------------ consumer groups

    @Test
    void listarConsumerGroupsDevuelveLosGrupos() {
        ListConsumerGroupsResult result = mock(ListConsumerGroupsResult.class);
        Collection<ConsumerGroupListing> grupos = List.of(new ConsumerGroupListing("g1", true));
        when(result.all()).thenReturn(KafkaFuture.completedFuture(grupos));
        when(adminClient.listConsumerGroups()).thenReturn(result);

        assertEquals(1, service.listConsumerGroups().size());
    }

    @Test
    void eliminarConsumerGroupExistenteNoFalla() {
        DeleteConsumerGroupsResult result = mock(DeleteConsumerGroupsResult.class);
        when(result.all()).thenReturn(ok());
        when(adminClient.deleteConsumerGroups(anyCollection())).thenReturn(result);

        service.deleteConsumerGroup("g1");

        verify(adminClient).deleteConsumerGroups(anyCollection());
    }

    @Test
    void eliminarConsumerGroupInexistenteDaNoEncontrado() {
        DeleteConsumerGroupsResult result = mock(DeleteConsumerGroupsResult.class);
        when(result.all()).thenReturn(fallido(new GroupIdNotFoundException("no existe")));
        when(adminClient.deleteConsumerGroups(anyCollection())).thenReturn(result);

        assertThrows(RecursoNoEncontradoException.class, () -> service.deleteConsumerGroup("fantasma"));
    }

    @Test
    void eliminarConsumerGroupConMiembrosActivosDaIllegalArgument() {
        DeleteConsumerGroupsResult result = mock(DeleteConsumerGroupsResult.class);
        when(result.all()).thenReturn(fallido(new GroupNotEmptyException("tiene miembros")));
        when(adminClient.deleteConsumerGroups(anyCollection())).thenReturn(result);

        assertThrows(IllegalArgumentException.class, () -> service.deleteConsumerGroup("g1"));
    }

    @Test
    void lagEsUltimoOffsetMenosOffsetConfirmado() {
        TopicPartition tp = new TopicPartition("pedidos", 0);

        ListConsumerGroupOffsetsResult offsets = mock(ListConsumerGroupOffsetsResult.class);
        when(offsets.partitionsToOffsetAndMetadata())
                .thenReturn(KafkaFuture.completedFuture(Map.of(tp, new OffsetAndMetadata(5L))));
        when(adminClient.listConsumerGroupOffsets("g1")).thenReturn(offsets);

        ListOffsetsResult latest = mock(ListOffsetsResult.class);
        when(latest.all()).thenReturn(KafkaFuture.completedFuture(
                Map.of(tp, new ListOffsetsResultInfo(12L, 0L, Optional.empty()))));
        when(adminClient.listOffsets(anyMap())).thenReturn(latest);

        List<KafkaAdminService.PartitionLag> lag = service.getConsumerGroupLag("g1");

        assertEquals(1, lag.size());
        assertEquals(5L, lag.get(0).committedOffset());
        assertEquals(12L, lag.get(0).latestOffset());
        assertEquals(7L, lag.get(0).lag());
    }

    @Test
    void lagSinOffsetsConfirmadosDevuelveListaVacia() {
        ListConsumerGroupOffsetsResult offsets = mock(ListConsumerGroupOffsetsResult.class);
        when(offsets.partitionsToOffsetAndMetadata()).thenReturn(KafkaFuture.completedFuture(Map.of()));
        when(adminClient.listConsumerGroupOffsets("g1")).thenReturn(offsets);

        assertTrue(service.getConsumerGroupLag("g1").isEmpty());
    }

    // -------------------------------------------------------------- cluster

    @Test
    void infoDelClusterIncluyeIdControladorYNodos() {
        Node nodo = new Node(1, "kafka1", 9092);
        DescribeClusterResult result = mock(DescribeClusterResult.class);
        when(result.clusterId()).thenReturn(KafkaFuture.completedFuture("cluster-abc"));
        when(result.controller()).thenReturn(KafkaFuture.completedFuture(nodo));
        when(result.nodes()).thenReturn(KafkaFuture.completedFuture(List.of(nodo)));
        when(adminClient.describeCluster()).thenReturn(result);

        Map<String, Object> info = service.getClusterInfo();

        assertEquals("cluster-abc", info.get("clusterId"));
        assertEquals(nodo, info.get("controller"));
    }

    @Test
    void infoDelClusterConErrorLanzaRuntime() {
        DescribeClusterResult result = mock(DescribeClusterResult.class);
        when(result.clusterId()).thenReturn(fallido(new TimeoutException("sin respuesta")));
        when(adminClient.describeCluster()).thenReturn(result);

        RuntimeException ex = assertThrows(RuntimeException.class, () -> service.getClusterInfo());

        assertTrue(ex.getMessage().startsWith("Error al obtener información del cluster Kafka"));
    }
}