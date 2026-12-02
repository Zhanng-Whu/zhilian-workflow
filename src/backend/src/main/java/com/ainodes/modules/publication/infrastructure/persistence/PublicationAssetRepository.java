package com.ainodes.modules.publication.infrastructure.persistence;
import com.ainodes.modules.publication.domain.PublicationAsset;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;
public interface PublicationAssetRepository extends JpaRepository<PublicationAsset, String> {
    interface AssetView {
        String getId(); String getArtifactId(); String getFileName(); int getSortOrder(); String getContentHash();
    }
    @org.springframework.data.jpa.repository.Query("select a.id as id, a.artifactId as artifactId, a.fileName as fileName, a.sortOrder as sortOrder, a.contentHash as contentHash from PublicationAsset a where a.draftId = :draftId and a.revision = :revision order by a.sortOrder")
    List<AssetView> findViews(@org.springframework.data.repository.query.Param("draftId") String draftId,
                            @org.springframework.data.repository.query.Param("revision") int revision);
    interface PageAssetView extends AssetView { String getDraftId(); }
    @org.springframework.data.jpa.repository.Query("select a.id as id, a.draftId as draftId, a.artifactId as artifactId, a.fileName as fileName, a.sortOrder as sortOrder, a.contentHash as contentHash from PublicationAsset a, PublicationDraft d where a.draftId=d.id and a.revision=d.revision and d.id in :draftIds order by a.draftId,a.sortOrder,a.id")
    List<PageAssetView> findPageViews(@org.springframework.data.repository.query.Param("draftIds") List<String> draftIds);
    List<PublicationAsset> findByDraftIdAndRevisionOrderBySortOrder(String draftId, int revision);
    Optional<PublicationAsset> findByAccessToken(String accessToken);
}
