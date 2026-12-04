package vn.kma.agent;

import java.io.*;
import java.nio.file.*;
import java.security.SecureRandom;
import java.util.*;
import javax.crypto.Cipher;
import javax.crypto.spec.*;

/** Local MOCK only. Encrypted snapshots, atomic replace; no Java deserialization. */
final class MockPersistence {
    private static Path defaultDirectory=Path.of(".local/mock-cards");
    static void configure(Path directory){defaultDirectory=directory;}
    static Path directory(){return Path.of(System.getenv().getOrDefault("KMA_MOCK_STORE", defaultDirectory.toString())).toAbsolutePath().normalize();}
    static List<InMemorySimulatorTransport> loadAll() throws Exception {
        Path dir=directory();Files.createDirectories(dir);secure(dir);
        var cards=new ArrayList<InMemorySimulatorTransport>();
        try(var paths=Files.list(dir)){
            for(Path path:paths.filter(p->p.getFileName().toString().matches("[0-9a-f-]{36}\\.card")).sorted().toList()){
                var card=new InMemorySimulatorTransport();card.backingFile=path;card.readState(new DataInputStream(new ByteArrayInputStream(decrypt(path))));cards.add(card);
            }
        }
        if(cards.isEmpty())cards.add(create());return cards;
    }
    static InMemorySimulatorTransport create(){
        try {Files.createDirectories(directory());secure(directory());var card=new InMemorySimulatorTransport();card.backingFile=directory().resolve(UUID.randomUUID()+".card");save(card);return card;}
        catch(Exception e){throw new IllegalStateException("Cannot persist MOCK card",e);}
    }
    private static void secure(Path path) throws IOException {
        var acl=Files.getFileAttributeView(path,java.nio.file.attribute.AclFileAttributeView.class);
        if(acl!=null){
            var entry=java.nio.file.attribute.AclEntry.newBuilder().setType(java.nio.file.attribute.AclEntryType.ALLOW).setPrincipal(acl.getOwner()).setPermissions(java.util.EnumSet.allOf(java.nio.file.attribute.AclEntryPermission.class));
            if(Files.isDirectory(path))entry.setFlags(java.nio.file.attribute.AclEntryFlag.DIRECTORY_INHERIT,java.nio.file.attribute.AclEntryFlag.FILE_INHERIT);
            acl.setAcl(java.util.List.of(entry.build()));
        }else if(Files.getFileAttributeView(path,java.nio.file.attribute.PosixFileAttributeView.class)!=null){
            Files.setPosixFilePermissions(path,java.nio.file.attribute.PosixFilePermissions.fromString(Files.isDirectory(path)?"rwx------":"rw-------"));
        }
    }
    private static byte[] key(Path dir) throws IOException {
        Path file=dir.resolve("store.key");
        if(!Files.exists(file)){byte[] value=new byte[32];new SecureRandom().nextBytes(value);Files.write(file,value,StandardOpenOption.CREATE_NEW);}
        byte[] key=Files.readAllBytes(file);if(key.length!=32)throw new IOException("Invalid MOCK store key");return key;
    }
    static void save(InMemorySimulatorTransport card) throws Exception {
        if(card.backingFile==null)return;
        var bytes=new ByteArrayOutputStream();card.writeState(new DataOutputStream(bytes));
        byte[] iv=new byte[12];new SecureRandom().nextBytes(iv);
        var cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,new SecretKeySpec(key(card.backingFile.getParent()),"AES"),new GCMParameterSpec(128,iv));
        byte[] data=cipher.doFinal(bytes.toByteArray());
        Path temp=Files.createTempFile(card.backingFile.getParent(),"snapshot-",".tmp");
        try(var output=Files.newOutputStream(temp)){output.write(iv);output.write(data);}
        try {Files.move(temp,card.backingFile,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);}
        catch(AtomicMoveNotSupportedException e){Files.move(temp,card.backingFile,StandardCopyOption.REPLACE_EXISTING);}
    }
    private static byte[] decrypt(Path file) throws Exception {
        long size=Files.size(file);if(size<28||size>40000)throw new IOException("Invalid MOCK snapshot size");
        byte[] bytes=Files.readAllBytes(file);var cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,new SecretKeySpec(key(file.getParent()),"AES"),new GCMParameterSpec(128,bytes,0,12));return cipher.doFinal(bytes,12,bytes.length-12);
    }
}
