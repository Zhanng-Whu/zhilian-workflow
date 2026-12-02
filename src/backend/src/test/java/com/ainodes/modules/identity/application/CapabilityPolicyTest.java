package com.ainodes.modules.identity.application;
import com.ainodes.modules.identity.domain.WorkspaceMember;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class CapabilityPolicyTest {
    @Test void publicationApprovalAlwaysRequiresExplicitGrant(){for(String role:List.of("OWNER","ADMIN","MEMBER","READER"))assertFalse(CapabilityPolicy.defaults(role).contains("publication.approve"));}
    @Test void readerCannotBeMadeWritable(){assertThrows(RuntimeException.class,()->CapabilityPolicy.validate("READER",Set.of("task.run")));WorkspaceMember m=new WorkspaceMember();m.setRole("READER");m.setCapabilitiesJson("[\"task.run\"]");assertEquals(Set.of(),CapabilityPolicy.effective(m));}
    @Test void memberCannotObtainOrganizationalAdministration(){for(String cap:List.of("member.manage","org.manage","task.stop.any"))assertThrows(RuntimeException.class,()->CapabilityPolicy.validate("MEMBER",Set.of(cap)));}
    @Test void explicitGrantsReplaceDefaults(){WorkspaceMember m=new WorkspaceMember();m.setRole("MEMBER");m.setCapabilitiesJson(CapabilityPolicy.encode("MEMBER",Set.of("board.edit")));assertEquals(Set.of("board.edit"),CapabilityPolicy.effective(m));}
    @Test void corruptedPoliciesFailClosed(){WorkspaceMember m=new WorkspaceMember();m.setRole("OWNER");m.setCapabilitiesJson("{broken");assertEquals(Set.of(),CapabilityPolicy.effective(m));}
    @Test void ownerRetainsManagementButCanExplicitlyApprove(){assertThrows(RuntimeException.class,()->CapabilityPolicy.validate("OWNER",Set.of("task.run")));assertTrue(CapabilityPolicy.validate("OWNER",CapabilityPolicy.ALL).contains("publication.approve"));}
}
